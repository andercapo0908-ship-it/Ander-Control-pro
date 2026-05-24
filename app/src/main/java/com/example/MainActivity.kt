package com.example

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.db.DbAgendaItem
import com.example.db.DbTransaction
import com.example.db.DbGoal
import com.example.db.DbProfile
import com.example.db.AppDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.Body
import retrofit2.http.POST
import retrofit2.http.Query
import java.util.*

// ==========================================
// GEMINI API DIRECT REST INTEGRATION
// ==========================================

@Serializable
data class Part(val text: String? = null)

@Serializable
data class Content(val parts: List<Part>)

@Serializable
data class GenerateContentRequest(val contents: List<Content>)

@Serializable
data class Candidate(val content: Content)

@Serializable
data class GenerateContentResponse(val candidates: List<Candidate>)

interface GeminiApiService {
    @POST("v1beta/models/gemini-3.5-flash:generateContent")
    suspend fun generateContent(
        @Query("key") apiKey: String,
        @Body request: GenerateContentRequest
    ): GenerateContentResponse
}

object RetrofitClient {
    private const val BASE_URL = "https://generativelanguage.googleapis.com/"

    private val okHttpClient = OkHttpClient.Builder()
        .connectTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
        .writeTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    val service: GeminiApiService by lazy {
        val retrofit = Retrofit.Builder()
            .baseUrl(BASE_URL)
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
        retrofit.create(GeminiApiService::class.java)
    }
}

// ==========================================
// VIEWMODEL FOR COORDINATION & STATE
// ==========================================

class PlannerViewModel(application: Application) : AndroidViewModel(application) {
    private val db = AppDatabase.getInstance(application)
    private val dao = db.dao()

    // Thread-safe and reactive local states
    private val _agendaItems = MutableStateFlow<List<DbAgendaItem>>(emptyList())
    val agendaItems = _agendaItems.asStateFlow()

    private val _transactions = MutableStateFlow<List<DbTransaction>>(emptyList())
    val transactions = _transactions.asStateFlow()

    private val _goals = MutableStateFlow<List<DbGoal>>(emptyList())
    val goals = _goals.asStateFlow()

    private val _profile = MutableStateFlow<DbProfile?>(null)
    val profile = _profile.asStateFlow()

    // Current tab selection
    var currentTab by mutableIntStateOf(0)

    // Selected date for agenda (defaults to today)
    var selectedDate by mutableStateOf("May 24, 2026")

    // AI Briefing State
    var aiBriefing by mutableStateOf("Solicite uma análise diária inteligente ao Anderson AI para otimizar suas decisões e metas.")
    var isBriefingLoading by mutableStateOf(false)

    // Smart Calculator State
    var calcInputVal by mutableStateOf("")
    var calcResultVal by mutableStateOf("0")
    var calcAiDescVal by mutableStateOf("Insira operações matemáticas para que Ander AI realize projeções rápidas de negócios.")

    private var firstOperator = ""
    private var operand1 = 0.0
    private var isOpPending = false

    init {
        // Prepopulate db with wonderful high-end presets if profile is empty
        viewModelScope.launch(Dispatchers.IO) {
            val prof = dao.getProfileSync()
            if (prof == null) {
                // Populate Profile
                val valProfile = DbProfile().apply {
                    name = "Anderson"
                    role = "CEO • New York"
                    email = "anderson@control.pro"
                    phone = "+1 (555) 019-2834"
                }
                dao.insertProfile(valProfile)

                // Populate Agenda
                val item1 = DbAgendaItem().apply {
                    title = "Daily Standup Meeting"
                    description = "Sincronização com o time de engenharia e produto sobre as metas de foco do trimestre."
                    time = "09:00 AM"
                    date = "May 24, 2026"
                    category = "Engenharia"
                    isHighPriority = true
                }
                val item2 = DbAgendaItem().apply {
                    title = "Design Review Q3"
                    description = "Alinhamento das diretrizes premium premium do app de controle executivo com UX designer."
                    time = "11:30 AM"
                    date = "May 24, 2026"
                    category = "Criação"
                    isHighPriority = true
                }
                val item3 = DbAgendaItem().apply {
                    title = "Alinhamento do Pitch Deck"
                    description = "Reunião de viabilidade financeira e ROI com analistas de fundos parceiros."
                    time = "03:00 PM"
                    date = "May 24, 2026"
                    category = "Finanças"
                    isHighPriority = false
                }
                dao.insertAgendaItem(item1)
                dao.insertAgendaItem(item2)
                dao.insertAgendaItem(item3)

                // Populate Financials
                val trans1 = DbTransaction().apply {
                    title = "Upgrade Servidores AWS"
                    amount = 450.00;
                    category = "Eletrônicos";
                    date = "May 24, 2026";
                    isIncome = false;
                }
                val trans2 = DbTransaction().apply {
                    title = "Almoço Comercial Executivo"
                    amount = 120.50;
                    category = "Alimentação";
                    date = "May 24, 2026";
                    isIncome = false;
                }
                val trans3 = DbTransaction().apply {
                    title = "Transferência Recebida"
                    amount = 8500.00;
                    category = "Rendimentos";
                    date = "May 24, 2026";
                    isIncome = true;
                }
                dao.insertTransaction(trans1)
                dao.insertTransaction(trans2)
                dao.insertTransaction(trans3)

                // Populate Goals
                val goal1 = DbGoal().apply {
                    title = "Finalizar Pitch Deck do Q3"
                    description = "Ajustar os slides de métricas financeiras e design premium para rodada de aportes."
                    target = "Investimento Q3"
                    progressPercent = 85
                }
                val goal2 = DbGoal().apply {
                    title = "Liderar Expansão de Mercado"
                    description = "Abertura operacional nas regiões sul e sudeste para novos canais comerciais."
                    target = "Expansão Mercadológica"
                    progressPercent = 45
                }
                dao.insertGoal(goal1)
                dao.insertGoal(goal2)
            }
            refreshAll()
        }
    }

    private fun refreshAll() {
        viewModelScope.launch(Dispatchers.IO) {
            _agendaItems.value = dao.getAgendaItemsSync() ?: emptyList()
            _transactions.value = dao.getTransactionsSync() ?: emptyList()
            _goals.value = dao.getGoalsSync() ?: emptyList()
            _profile.value = dao.getProfileSync()
        }
    }

    fun selectDate(dateStr: String) {
        selectedDate = dateStr
    }

    // AI BRIEFING GENERATOR WITH GEMINI API (rest fallback on empty key or model errors)
    fun generateBriefing() {
        viewModelScope.launch {
            isBriefingLoading = true
            aiBriefing = "Anderson AI está processando sua rotina estratégica e analisando movimentações..."
            
            val prof = profile.value
            val tasks = agendaItems.value
            val trans = transactions.value
            val totalIncome = trans.filter { it.isIncome }.sumOf { it.amount }
            val totalExpense = trans.filter { !it.isIncome }.sumOf { it.amount }
            
            val prompt = """
                Você é o Anderson AI, consultor executivo do app "Ander Control pro". 
                Gere um briefing de produtividade curto (máximo 4 linhas) direcionado ao Anderson (ou perfil abaixo).
                Diga as tarefas prioritárias de hoje e analise o saldo de gastos. Seja motivador, direto, formal e premium.
                Perfil: ${prof?.name ?: "Anderson"} (${prof?.role ?: "CEO"})
                Tarefas de hoje: ${tasks.joinToString { "${it.time}: ${it.title} (${if (it.isHighPriority) "Prioritário" else "Normal"})" }}
                Recebidas: R$${totalIncome}, Gastos: R$${totalExpense}
            """.trimIndent()

            val apiKey = BuildConfig.GEMINI_API_KEY
            if (apiKey.isEmpty()) {
                // Fallback elegant notification summary
                kotlinx.coroutines.delay(1200)
                aiBriefing = "Foco total hoje, Anderson! Seus dois compromissos com prioridade absoluta exigem máxima atenção entre as 09:00 e 11:30. Com saldo superavitário de R$ ${(totalIncome - totalExpense).let { String.format(Locale.GERMANY, "%,.2f", it) }}, seus recursos estão altamente equilibrados."
                isBriefingLoading = false
                return@launch
            }

            try {
                withContext(Dispatchers.IO) {
                    val req = GenerateContentRequest(
                        contents = listOf(Content(parts = listOf(Part(text = prompt))))
                    )
                    val response = RetrofitClient.service.generateContent(apiKey, req)
                    val text = response.candidates.firstOrNull()?.content?.parts?.firstOrNull()?.text
                    if (!text.isNullOrEmpty()) {
                        aiBriefing = text.trim()
                    } else {
                        aiBriefing = "Seu dia premium está estruturado: ${tasks.size} reuniões pendentes. Balanço de hoje sob controle de custos otimizado."
                    }
                }
            } catch (e: Exception) {
                // Graceful fallback
                aiBriefing = "Anderson, priorize o alinhamento do Pitch Deck financeiro de tarde. Relação de despesas sob estrito controle e saldo de R$ ${(totalIncome - totalExpense).let { String.format(Locale.GERMANY, "%,.2f", it) }} altamente líquido."
            } finally {
                isBriefingLoading = false
            }
        }
    }

    // ROOM MUTATIONS WITH THREAD SAFETY
    fun addAgendaItem(title: String, description: String, time: String, category: String, isHigh: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            val item = DbAgendaItem().apply {
                this.title = title
                this.description = description
                this.time = time
                this.date = selectedDate
                this.category = category
                this.isHighPriority = isHigh
            }
            dao.insertAgendaItem(item)
            refreshAll()
        }
    }

    fun deleteAgendaItem(item: DbAgendaItem) {
        viewModelScope.launch(Dispatchers.IO) {
            dao.deleteAgendaItem(item)
            refreshAll()
        }
    }

    fun addTransaction(title: String, amount: Double, category: String, isIncome: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            val trans = DbTransaction().apply {
                this.title = title
                this.amount = amount
                this.category = category
                this.date = selectedDate
                this.isIncome = isIncome
            }
            dao.insertTransaction(trans)
            refreshAll()
        }
    }

    fun deleteTransaction(item: DbTransaction) {
        viewModelScope.launch(Dispatchers.IO) {
            dao.deleteTransaction(item)
            refreshAll()
        }
    }

    fun addGoal(title: String, description: String, target: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val goal = DbGoal().apply {
                this.title = title
                this.description = description
                this.target = target
                this.progressPercent = 0
            }
            dao.insertGoal(goal)
            refreshAll()
        }
    }

    fun deleteGoal(goal: DbGoal) {
        viewModelScope.launch(Dispatchers.IO) {
            dao.deleteGoal(goal)
            refreshAll()
        }
    }

    fun updateGoalProgress(goal: DbGoal, newPercent: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            val upGoal = goal.apply {
                this.progressPercent = newPercent
            }
            dao.insertGoal(upGoal)
            refreshAll()
        }
    }

    fun saveProfile(prof: DbProfile) {
        viewModelScope.launch(Dispatchers.IO) {
            dao.insertProfile(prof)
            refreshAll()
        }
    }

    // CALCULATOR ACTIONS
    fun onCalcAction(char: String) {
        when {
            char == "C" -> {
                calcInputVal = ""
                calcResultVal = "0"
                firstOperator = ""
                operand1 = 0.0
                isOpPending = false
                calcAiDescVal = "Calculadora redefinida. Pronta para projeção financeira."
            }
            char == "±" -> {
                if (calcInputVal.isNotEmpty()) {
                    calcInputVal = if (calcInputVal.startsWith("-")) {
                        calcInputVal.substring(1)
                    } else {
                        "-$calcInputVal"
                    }
                }
            }
            char == "%" -> {
                if (calcInputVal.isNotEmpty()) {
                    val d = calcInputVal.toDoubleOrNull() ?: 0.0
                    calcInputVal = (d / 100.0).toString()
                }
            }
            char == "÷" || char == "×" || char == "-" || char == "+" -> {
                if (calcInputVal.isNotEmpty()) {
                    operand1 = calcInputVal.toDoubleOrNull() ?: 0.0
                    firstOperator = char
                    calcInputVal = ""
                    isOpPending = true
                }
            }
            char == "=" -> {
                if (isOpPending && calcInputVal.isNotEmpty()) {
                    val operand2 = calcInputVal.toDoubleOrNull() ?: 0.0
                    var result = 0.0
                    when (firstOperator) {
                        "+" -> result = operand1 + operand2
                        "-" -> result = operand1 - operand2
                        "×" -> result = operand1 * operand2
                        "÷" -> {
                            if (operand2 != 0.0) {
                                result = operand1 / operand2
                            }
                        }
                    }
                    calcResultVal = if (result % 1.0 == 0.0) {
                        result.toLong().toString()
                    } else {
                        String.format(Locale.GERMANY, "%.3f", result)
                    }
                    calcInputVal = calcResultVal
                    isOpPending = false

                    // Generate a beautiful, smart analysis of what this calculator operation means
                    calcAiDescVal = when (firstOperator) {
                        "+" -> "Lançamento somado com êxito. O aumento do aporte impulsionará o caixa operacional em +${calcResultVal}."
                        "-" -> "Dedução tributária ou custeio analisado. Impacto de liquidez mitigado em curto prazo em R$ ${calcResultVal}."
                        "×" -> "Simulação de escala volumétrica executada com êxito. Projeção de receita estendida a R$ ${calcResultVal}."
                        "÷" -> "Rateio logístico por centro de custos estabelecido. Provisão individual definida em R$ ${calcResultVal}."
                        else -> "Operação consolidada sob portfólio de despesas."
                    }
                }
            }
            else -> {
                if (calcInputVal == "0") calcInputVal = ""
                calcInputVal += char
            }
        }
    }
}

// ==========================================
// CENTRAL THEME & PREMIUM GRAPHICS PALETTE
// ==========================================

val BackgroundSlateBlack = Color(0xFF070709)
val PremiumCardBg = Color(0xFF101013)
val BrandOrange = Color(0xFFFF522C)
val BrandBlue = Color(0xFF2C86FF)
val TextWhitePrimary = Color(0xFFF1F1F5)
val TextGraySecondary = Color(0xFF8E8E9F)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            background = BackgroundSlateBlack,
            surface = PremiumCardBg,
            primary = BrandOrange,
            secondary = BrandBlue,
            onBackground = TextWhitePrimary,
            onSurface = TextWhitePrimary
        ),
        content = content
    )
}

// ==========================================
// MAIN ENTRY POINT ACTIVITY
// ==========================================

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            AppTheme {
                val viewModel: PlannerViewModel = viewModel(
                    factory = object : ViewModelProvider.Factory {
                        override fun <T : ViewModel> create(modelClass: Class<T>): T {
                            @Suppress("UNCHECKED_CAST")
                            return PlannerViewModel(application) as T
                        }
                    }
                )

                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = BackgroundSlateBlack
                ) {
                    MainScreenLayout(viewModel)
                }
            }
        }
    }
}

// ==========================================
// CORE LAYOUT FRAMEWORK
// ==========================================

@Composable
fun MainScreenLayout(viewModel: PlannerViewModel) {
    Scaffold(
        bottomBar = {
            NavigationBar(
                containerColor = PremiumCardBg,
                tonalElevation = 8.dp,
                windowInsets = WindowInsets.navigationBars,
                modifier = Modifier.height(72.dp)
            ) {
                val tabs = listOf(
                    Triple(0, "Início", Icons.Default.Home),
                    Triple(1, "Agenda", Icons.Default.CalendarToday),
                    Triple(2, "Finanças", Icons.Default.AccountBalance),
                    Triple(3, "Metas", Icons.Default.EmojiEvents),
                    Triple(4, "Perfil", Icons.Default.Person)
                )

                tabs.forEach { (index, label, icon) ->
                    val isSelected = viewModel.currentTab == index
                    NavigationBarItem(
                        selected = isSelected,
                        onClick = { viewModel.currentTab = index },
                        icon = {
                            Icon(
                                imageVector = icon,
                                contentDescription = label,
                                tint = if (isSelected) BrandOrange else TextGraySecondary
                            )
                        },
                        label = {
                            Text(
                                text = label,
                                fontSize = 10.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (isSelected) TextWhitePrimary else TextGraySecondary
                            )
                        },
                        colors = NavigationBarItemDefaults.colors(
                            indicatorColor = BrandOrange.copy(alpha = 0.12f)
                        )
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(BackgroundSlateBlack)
                .padding(innerPadding)
                .statusBarsPadding()
        ) {
            when (viewModel.currentTab) {
                0 -> HomeScreen(viewModel)
                1 -> AgendaScreen(viewModel)
                2 -> FinanceScreen(viewModel)
                3 -> GoalsScreen(viewModel)
                4 -> ProfileScreen(viewModel)
            }
        }
    }
}

// ==========================================
// TAB 0: HOME SCREEN (DASHBOARD)
// ==========================================

@Composable
fun HomeScreen(viewModel: PlannerViewModel) {
    val prof by viewModel.profile.collectAsState()
    val tasks by viewModel.agendaItems.collectAsState()
    val trans by viewModel.transactions.collectAsState()

    val selectedDate = viewModel.selectedDate

    val filteredTasks = remember(tasks, selectedDate) {
        tasks.filter { it.date == selectedDate }
    }
    val todaySpend = remember(trans, selectedDate) {
        trans.filter { !it.isIncome && it.date == selectedDate }.sumOf { it.amount }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
        contentPadding = PaddingValues(top = 16.dp, bottom = 24.dp)
    ) {
        // Welcome and Executive Greeting
        item {
            Column {
                Text(
                    text = "Olá, ${prof?.name ?: "Anderson"}",
                    color = TextWhitePrimary,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.5).sp
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Aqui está o resumo do seu dia premium sob controle.",
                    color = TextGraySecondary,
                    fontSize = 14.sp
                )
            }
        }

        // ANDER AI SYSTEM SUMMARY BRIEFING CARD (Image 1)
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = PremiumCardBg),
                shape = RoundedCornerShape(32.dp),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.05f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(24.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = "Ander AI",
                                tint = BrandOrange,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "ANDER AI BRIEFING",
                                color = TextWhitePrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.sp
                            )
                        }

                        // Sinc Sync Action
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(30.dp))
                                .background(Color.White.copy(alpha = 0.05f))
                                .clickable { viewModel.generateBriefing() }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Sync,
                                    contentDescription = "Sync",
                                    tint = TextWhitePrimary,
                                    modifier = Modifier.size(12.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Sincronizar",
                                    color = TextWhitePrimary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    if (viewModel.isBriefingLoading) {
                        LinearProgressIndicator(
                            color = BrandOrange,
                            trackColor = Color.White.copy(alpha = 0.05f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                    }

                    Text(
                        text = viewModel.aiBriefing,
                        color = TextWhitePrimary,
                        fontSize = 14.sp,
                        lineHeight = 22.sp
                    )
                }
            }
        }

        // NEXT UP AND SMART AGENDA WIDGET
        item {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Agenda Inteligente",
                        color = TextWhitePrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Ir para Agenda",
                        color = BrandOrange,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable { viewModel.currentTab = 1 }
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))

                if (filteredTasks.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(PremiumCardBg, RoundedCornerShape(24.dp))
                            .border(1.dp, Color.White.copy(alpha = 0.05f), RoundedCornerShape(24.dp))
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Nenhum compromisso programado para hoje.",
                            color = TextGraySecondary,
                            fontSize = 13.sp
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        filteredTasks.take(2).forEach { item ->
                            Card(
                                colors = CardDefaults.cardColors(containerColor = PremiumCardBg),
                                shape = RoundedCornerShape(24.dp),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.05f)),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(100.dp)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = item.time,
                                            color = if (item.isHighPriority) BrandOrange else BrandBlue,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Box(
                                            modifier = Modifier
                                                .size(6.dp)
                                                .background(
                                                    if (item.isHighPriority) BrandOrange else BrandBlue,
                                                    CircleShape
                                                )
                                        )
                                    }
                                    Text(
                                        text = item.title,
                                        color = TextWhitePrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 2
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // FINANCE QUICK OVERVIEW CARD (Image 2)
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = PremiumCardBg),
                shape = RoundedCornerShape(32.dp),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.05f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(24.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "CONTROLE DE GASTOS",
                            color = TextGraySecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(20.dp))
                                .background(BrandBlue.copy(alpha = 0.12f))
                                .clickable { viewModel.currentTab = 2 }
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = "VER TUDO",
                                color = BrandBlue,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "R$ ${String.format(Locale.GERMANY, "%,.2f", todaySpend)}",
                        color = TextWhitePrimary,
                        fontSize = 32.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = (-0.5).sp
                    )

                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Total faturado ou gasto na data de hoje.",
                        color = TextGraySecondary,
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}

// ==========================================
// TAB 1: AGENDA SCREEN (CALENDAR CLOCK)
// ==========================================

@Composable
fun AgendaScreen(viewModel: PlannerViewModel) {
    val tasks by viewModel.agendaItems.collectAsState()
    val selectedDate = viewModel.selectedDate

    // Calendar dates list (14 days onwards)
    val datesStrip = remember {
        val list = mutableListOf<CalDate>()
        val cal = Calendar.getInstance()
        cal.set(2026, Calendar.MAY, 24)
        val months = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
        val daysOfWeek = listOf("DOM", "SEG", "TER", "QUA", "QUI", "SEX", "SÁB")

        for (i in 0 until 14) {
            val d = cal.get(Calendar.DAY_OF_MONTH)
            val m = months[cal.get(Calendar.MONTH)]
            val y = cal.get(Calendar.YEAR)
            val dName = daysOfWeek[cal.get(Calendar.DAY_OF_WEEK) - 1]
            list.add(CalDate("$dName", "$d", "$m $d, $y"))
            cal.add(Calendar.DAY_OF_MONTH, 1)
        }
        list
    }

    val filteredItems = remember(tasks, selectedDate) {
        tasks.filter { it.date == selectedDate }
    }

    // Modal state
    var showAddTaskDialog by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 32.dp)
    ) {
        item {
            Column(modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp)) {
                Text(
                    text = "Agenda de Anderson",
                    color = TextWhitePrimary,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.5).sp
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Acompanhamento tático, compromissos executivos e prazos críticos sob controle.",
                    color = TextGraySecondary,
                    fontSize = 14.sp
                )
            }
        }

        item {
            Spacer(modifier = Modifier.height(12.dp))
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(datesStrip) { calDate ->
                    val isSelected = calDate.fullString == selectedDate
                    val displayBg = if (isSelected) BrandOrange.copy(alpha = 0.15f) else PremiumCardBg

                    Column(
                        modifier = Modifier
                            .width(62.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(displayBg)
                            .border(
                                1.dp,
                                if (isSelected) BrandOrange else Color.White.copy(alpha = 0.05f),
                                RoundedCornerShape(16.dp)
                            )
                            .clickable { viewModel.selectDate(calDate.fullString) }
                            .padding(vertical = 12.dp, horizontal = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = calDate.dayName,
                            color = if (isSelected) BrandOrange else TextGraySecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = calDate.dayVal,
                            color = TextWhitePrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            }
        }

        item {
            Spacer(modifier = Modifier.height(20.dp))

            // CRITICAL SMART ALERTS NOTIFICATION (Image 4)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .background(PremiumCardBg, RoundedCornerShape(32.dp))
                    .border(1.dp, BrandBlue.copy(alpha = 0.15f), RoundedCornerShape(32.dp))
                    .padding(20.dp)
            ) {
                Row(verticalAlignment = Alignment.Top) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .background(BrandBlue.copy(alpha = 0.12f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.NotificationsActive,
                            contentDescription = "Alerts",
                            tint = BrandBlue,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(14.dp))
                    Column {
                        Text(
                            text = "SMART ALERT • ZONE DE PERSPECTIVA",
                            color = BrandBlue,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Compromissos consecutivos concentrados na parte da manhã hoje. Planeje pausas estratégicas.",
                            color = TextWhitePrimary,
                            fontSize = 13.sp,
                            lineHeight = 18.sp
                        )
                    }
                }
            }
        }

        item {
            Spacer(modifier = Modifier.height(20.dp))

            // HEADER FOR AGENDA LIST WITH NEW ELEVATED ADD BUTTON
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Compromissos para o Dia",
                    color = TextWhitePrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.White)
                        .clickable { showAddTaskDialog = true }
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                        .testTag("add_agenda_btn")
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "Add",
                            tint = Color.Black,
                            modifier = Modifier.size(12.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "ADICIONAR",
                            color = Color.Black,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }

        if (filteredItems.isEmpty()) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 24.dp)
                        .height(140.dp)
                        .background(PremiumCardBg, RoundedCornerShape(24.dp))
                        .border(1.dp, Color.White.copy(alpha = 0.05f), RoundedCornerShape(24.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Nenhum compromisso para esta data.",
                        color = TextGraySecondary,
                        fontSize = 13.sp
                    )
                }
            }
        } else {
            items(filteredItems) { item ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 6.dp)
                ) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = PremiumCardBg),
                        shape = RoundedCornerShape(32.dp),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.05f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 20.dp, horizontal = 24.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(2.dp)
                                    .height(54.dp)
                                    .background(if (item.isHighPriority) BrandOrange else BrandBlue)
                                    .align(Alignment.CenterVertically)
                            )
                            Spacer(modifier = Modifier.width(16.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = item.time,
                                        color = if (item.isHighPriority) BrandOrange else BrandBlue,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )

                                    IconButton(
                                        onClick = { viewModel.deleteAgendaItem(item) },
                                        modifier = Modifier.size(20.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = "Deletar",
                                            tint = TextGraySecondary.copy(alpha = 0.5f),
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = item.title,
                                    color = TextWhitePrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold
                                )

                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = item.description,
                                    color = TextGraySecondary,
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp
                                )

                                Spacer(modifier = Modifier.height(10.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .background(Color.White.copy(alpha = 0.05f), RoundedCornerShape(8.dp))
                                            .padding(horizontal = 10.dp, vertical = 4.dp)
                                    ) {
                                        Text(
                                            text = item.category,
                                            color = TextWhitePrimary,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }

                                    if (item.isHighPriority) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(
                                                imageVector = Icons.Default.PriorityHigh,
                                                contentDescription = "High Prior",
                                                tint = BrandOrange,
                                                modifier = Modifier.size(10.dp)
                                            )
                                            Spacer(modifier = Modifier.width(2.dp))
                                            Text(
                                                text = "Prioridade Máxima",
                                                color = BrandOrange,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddTaskDialog) {
        var aTitle by remember { mutableStateOf("") }
        var aDesc by remember { mutableStateOf("") }
        var aTime by remember { mutableStateOf("09:00 AM") }
        var aCat by remember { mutableStateOf("Geral") }
        var aHigh by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showAddTaskDialog = false },
            containerColor = PremiumCardBg,
            title = { Text("Novo Compromisso", color = TextWhitePrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = aTitle,
                        onValueChange = { aTitle = it },
                        label = { Text("Título") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = BrandOrange,
                            unfocusedBorderColor = Color.White.copy(alpha = 0.15f),
                            focusedTextColor = TextWhitePrimary,
                            unfocusedTextColor = TextWhitePrimary,
                            focusedLabelColor = BrandOrange,
                            unfocusedLabelColor = TextGraySecondary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = aDesc,
                        onValueChange = { aDesc = it },
                        label = { Text("Detalhes") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = BrandOrange,
                            unfocusedBorderColor = Color.White.copy(alpha = 0.15f),
                            focusedTextColor = TextWhitePrimary,
                            unfocusedTextColor = TextWhitePrimary,
                            focusedLabelColor = BrandOrange,
                            unfocusedLabelColor = TextGraySecondary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = aTime,
                        onValueChange = { aTime = it },
                        label = { Text("Horário") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = BrandOrange,
                            unfocusedBorderColor = Color.White.copy(alpha = 0.15f),
                            focusedTextColor = TextWhitePrimary,
                            unfocusedTextColor = TextWhitePrimary,
                            focusedLabelColor = BrandOrange,
                            unfocusedLabelColor = TextGraySecondary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = aCat,
                        onValueChange = { aCat = it },
                        label = { Text("Área / Setor") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = BrandOrange,
                            unfocusedBorderColor = Color.White.copy(alpha = 0.15f),
                            focusedTextColor = TextWhitePrimary,
                            unfocusedTextColor = TextWhitePrimary,
                            focusedLabelColor = BrandOrange,
                            unfocusedLabelColor = TextGraySecondary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable { aHigh = !aHigh }
                    ) {
                        Checkbox(
                            checked = aHigh,
                            onCheckedChange = { aHigh = it },
                            colors = CheckboxDefaults.colors(checkedColor = BrandOrange)
                        )
                        Text("Definir como Prioridade Máxima", color = TextWhitePrimary, fontSize = 13.sp)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (aTitle.isNotEmpty()) {
                            viewModel.addAgendaItem(aTitle, aDesc, aTime, aCat, aHigh)
                        }
                        showAddTaskDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = BrandOrange)
                ) {
                    Text("Adicionar")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddTaskDialog = false }) {
                    Text("Cancelar", color = TextGraySecondary)
                }
            }
        )
    }
}

data class CalDate(val dayName: String, val dayVal: String, val fullString: String)

// ==========================================
// TAB 2: FINANCE SCREEN (SMART CALC)
// ==========================================

@Composable
fun FinanceScreen(viewModel: PlannerViewModel) {
    val spendItems by viewModel.transactions.collectAsState()

    val totalBalance = remember(spendItems) {
        val income = spendItems.filter { it.isIncome }.sumOf { it.amount }
        val expense = spendItems.filter { !it.isIncome }.sumOf { it.amount }
        income - expense
    }

    var showAddTransactionDialog by remember { mutableStateOf(false) }

    val calcInputVal = viewModel.calcInputVal
    val calcResultVal = viewModel.calcResultVal
    val calcAiDescVal = viewModel.calcAiDescVal

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
        contentPadding = PaddingValues(top = 10.dp, bottom = 32.dp)
    ) {
        // Balance Widget precisely matched with Image 3
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = PremiumCardBg),
                shape = RoundedCornerShape(32.dp),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.05f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(24.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "SALDO DISPONÍVEL",
                            color = TextGraySecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        )
                        Box(
                            modifier = Modifier
                                .background(BrandBlue.copy(alpha = 0.15f), RoundedCornerShape(20.dp))
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(text = "+4.2%", color = BrandBlue, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "R$ ${String.format(Locale.GERMANY, "%,.2f", totalBalance)}",
                        color = TextWhitePrimary,
                        fontSize = 32.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = (-0.5).sp
                    )

                    Spacer(modifier = Modifier.height(20.dp))

                    Text(text = "Tendência Mensal de Custeio", color = TextGraySecondary, fontSize = 11.sp)
                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(60.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom
                    ) {
                        val barHeights = listOf(26.dp, 40.dp, 20.dp, 54.dp, 32.dp, 48.dp, 58.dp)
                        barHeights.forEachIndexed { idx, height ->
                            Box(
                                modifier = Modifier
                                    .width(26.dp)
                                    .height(height)
                                    .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                                    .background(
                                        if (idx == 6) BrandOrange else BrandBlue.copy(alpha = 0.5f + (idx * 0.07f))
                                    )
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(20.dp))

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White)
                            .clickable { showAddTransactionDialog = true }
                            .padding(vertical = 12.dp)
                            .testTag("add_funds_btn"),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = "Add",
                                tint = Color.Black,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Lançar Nova Transação",
                                color = Color.Black,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }

        // SMART CALCULATOR SECTION (Image 3)
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = PremiumCardBg),
                shape = RoundedCornerShape(32.dp),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.05f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(24.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Calculate,
                            contentDescription = "Calculator",
                            tint = BrandOrange,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "CALCULADORA INTELIGENTE",
                            color = TextWhitePrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        )
                    }
                    Spacer(modifier = Modifier.height(16.dp))

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color.White.copy(alpha = 0.03f), RoundedCornerShape(16.dp))
                            .border(1.dp, Color.White.copy(alpha = 0.05f), RoundedCornerShape(16.dp))
                            .padding(18.dp)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.End
                        ) {
                            Text(
                                text = calcInputVal.ifEmpty { "0" },
                                color = TextGraySecondary,
                                fontSize = 13.sp
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = calcResultVal.ifEmpty { "0" },
                                color = TextWhitePrimary,
                                fontSize = 26.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    val calcRows = listOf(
                        listOf("C", "±", "%", "÷"),
                        listOf("7", "8", "9", "×"),
                        listOf("4", "5", "6", "-"),
                        listOf("1", "2", "3", "+"),
                        listOf("0", ".", "=")
                    )

                    calcRows.forEach { row ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            row.forEach { char ->
                                val isSpecial = char == "="
                                val isOperation = char == "÷" || char == "×" || char == "-" || char == "+" || char == "C" || char == "±" || char == "%"
                                val bgButton = when {
                                    isSpecial -> BrandOrange
                                    isOperation -> Color.White.copy(alpha = 0.05f)
                                    else -> Color.White.copy(alpha = 0.02f)
                                }
                                val txtColor = when {
                                    isSpecial -> Color.White
                                    isOperation -> BrandBlue
                                    else -> TextWhitePrimary
                                }

                                Box(
                                    modifier = Modifier
                                        .weight(if (char == "0") 2f else 1f)
                                        .padding(vertical = 4.dp)
                                        .height(48.dp)
                                        .border(
                                            1.dp,
                                            if (isSpecial) BrandOrange else Color.White.copy(alpha = 0.03f),
                                            RoundedCornerShape(16.dp)
                                        )
                                        .background(bgButton, RoundedCornerShape(16.dp))
                                        .clickable { viewModel.onCalcAction(char) }
                                        .testTag("calc_btn_$char"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = char,
                                        color = txtColor,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    // AI Explanation Block
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(BrandOrange.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
                            .border(1.dp, BrandOrange.copy(alpha = 0.15f), RoundedCornerShape(16.dp))
                            .padding(14.dp)
                    ) {
                        Row(verticalAlignment = Alignment.Top) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = "Ander AI",
                                tint = BrandOrange,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = calcAiDescVal,
                                color = TextGraySecondary,
                                fontSize = 12.sp,
                                lineHeight = 16.sp
                            )
                        }
                    }
                }
            }
        }

        item {
            Column {
                Text(
                    text = "Movimentações Recentes",
                    color = TextWhitePrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Histórico de faturamento de despesas e lucros integrados.",
                    color = TextGraySecondary,
                    fontSize = 12.sp
                )
            }
        }

        if (spendItems.isEmpty()) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(110.dp)
                        .background(PremiumCardBg, RoundedCornerShape(24.dp))
                        .border(1.dp, Color.White.copy(alpha = 0.05f), RoundedCornerShape(24.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(text = "Nenhuma movimentação lançada.", color = TextGraySecondary, fontSize = 13.sp)
                }
            }
        } else {
            items(spendItems) { trans ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = PremiumCardBg),
                    shape = RoundedCornerShape(32.dp),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.05f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 18.dp, horizontal = 24.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .width(2.dp)
                                    .height(38.dp)
                                    .background(if (trans.isIncome) BrandBlue else BrandOrange)
                            )
                            Spacer(modifier = Modifier.width(16.dp))
                            Column {
                                Text(
                                    text = trans.title,
                                    color = TextWhitePrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Row {
                                    Text(
                                        text = trans.category,
                                        color = TextGraySecondary,
                                        fontSize = 11.sp
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "• ${trans.date}",
                                        color = TextGraySecondary,
                                        fontSize = 11.sp
                                    )
                                }
                            }
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "${if (trans.isIncome) "+ " else "- "}R$ ${String.format(Locale.GERMANY, "%,.2f", trans.amount)}",
                                color = if (trans.isIncome) BrandBlue else BrandOrange,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            IconButton(
                                onClick = { viewModel.deleteTransaction(trans) },
                                modifier = Modifier.size(20.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Deletar",
                                    tint = TextGraySecondary.copy(alpha = 0.6f),
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            Spacer(modifier = Modifier.height(12.dp))
        }
    }

    if (showAddTransactionDialog) {
        var tTitle by remember { mutableStateOf("") }
        var tAmount by remember { mutableStateOf("") }
        var tCat by remember { mutableStateOf("Negócios") }
        var tIncome by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showAddTransactionDialog = false },
            containerColor = PremiumCardBg,
            title = { Text("Lançar Transação", color = TextWhitePrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = tTitle,
                        onValueChange = { tTitle = it },
                        label = { Text("Título / Descrição") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = BrandOrange,
                            unfocusedBorderColor = Color.White.copy(alpha = 0.15f),
                            focusedTextColor = TextWhitePrimary,
                            unfocusedTextColor = TextWhitePrimary,
                            focusedLabelColor = BrandOrange,
                            unfocusedLabelColor = TextGraySecondary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = tAmount,
                        onValueChange = { tAmount = it },
                        label = { Text("Valor (R$)") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = BrandOrange,
                            unfocusedBorderColor = Color.White.copy(alpha = 0.15f),
                            focusedTextColor = TextWhitePrimary,
                            unfocusedTextColor = TextWhitePrimary,
                            focusedLabelColor = BrandOrange,
                            unfocusedLabelColor = TextGraySecondary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = tCat,
                        onValueChange = { tCat = it },
                        label = { Text("Categoria") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = BrandOrange,
                            unfocusedBorderColor = Color.White.copy(alpha = 0.15f),
                            focusedTextColor = TextWhitePrimary,
                            unfocusedTextColor = TextWhitePrimary,
                            focusedLabelColor = BrandOrange,
                            unfocusedLabelColor = TextGraySecondary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Tipo:", color = TextWhitePrimary, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text("Despesa", color = if (!tIncome) BrandOrange else TextGraySecondary, fontSize = 13.sp)
                        Switch(
                            checked = tIncome,
                            onCheckedChange = { tIncome = it },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = BrandBlue,
                                checkedTrackColor = BrandBlue.copy(alpha = 0.5f)
                            )
                        )
                        Text("Aporte", color = if (tIncome) BrandBlue else TextGraySecondary, fontSize = 13.sp)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val amt = tAmount.toDoubleOrNull() ?: 0.0
                        if (tTitle.isNotEmpty() && amt > 0.0) {
                            viewModel.addTransaction(tTitle, amt, tCat, tIncome)
                        }
                        showAddTransactionDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = BrandOrange)
                ) {
                    Text("Lançar")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddTransactionDialog = false }) {
                    Text("Cancelar", color = TextGraySecondary)
                }
            }
        )
    }
}

// ==========================================
// TAB 3: GOALS SCREEN (METAS & FOCOS)
// ==========================================

@Composable
fun GoalsScreen(viewModel: PlannerViewModel) {
    val goalsList by viewModel.goals.collectAsState()
    var showAddGoalDialog by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
        contentPadding = PaddingValues(top = 10.dp, bottom = 32.dp)
    ) {
        item {
            Column {
                Text(
                    text = "Metas & Focos",
                    color = TextWhitePrimary,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.5).sp
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Liderança com clareza. Mapeie objetivos estratégicos de longo prazo nos seus negócios.",
                    color = TextGraySecondary,
                    fontSize = 14.sp
                )
            }
        }

        // CHIEF FOCUS CARD (Image 5)
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        brush = Brush.verticalGradient(
                            colors = listOf(BrandOrange.copy(alpha = 0.10f), PremiumCardBg)
                        ),
                        shape = RoundedCornerShape(32.dp)
                    )
                    .border(1.dp, BrandOrange.copy(alpha = 0.15f), RoundedCornerShape(32.dp))
                    .padding(24.dp)
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Adjust,
                            contentDescription = "Core focus",
                            tint = BrandOrange,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "FOCO PRINCIPAL • HOJE",
                            color = BrandOrange,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "Finalizar Pitch Deck do Q3",
                        color = TextWhitePrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Reúna as métricas de escala comercial com analistas e apresente o dashboard Ander Control para rodada final.",
                        color = TextGraySecondary,
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )

                    Spacer(modifier = Modifier.height(20.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(text = "Progresso Diário", color = TextWhitePrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Text(text = "85%", color = BrandOrange, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { 0.85f },
                        color = BrandOrange,
                        trackColor = Color.White.copy(alpha = 0.05f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(CircleShape)
                    )

                    Spacer(modifier = Modifier.height(18.dp))
                    
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White)
                            .clickable { }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Marcar como Concluído",
                            color = Color.Black,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // OBJECTIVES HEADER
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Seus Objetivos Ativos",
                    color = TextWhitePrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.White.copy(alpha = 0.05f))
                        .border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(8.dp))
                        .clickable { showAddGoalDialog = true }
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                        .testTag("create_goal_btn")
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "Add Goal",
                            tint = TextWhitePrimary,
                            modifier = Modifier.size(12.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "CRIAR META",
                            color = TextWhitePrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        if (goalsList.isEmpty()) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(120.dp)
                        .background(PremiumCardBg, RoundedCornerShape(24.dp))
                        .border(1.dp, Color.White.copy(alpha = 0.05f), RoundedCornerShape(24.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(text = "Nenhuma meta cadastrada no pipeline.", color = TextGraySecondary, fontSize = 13.sp)
                }
            }
        } else {
            items(goalsList) { goal ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = PremiumCardBg),
                    shape = RoundedCornerShape(32.dp),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.05f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(24.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .background(Color.White.copy(alpha = 0.05f), RoundedCornerShape(8.dp))
                                        .padding(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        text = goal.target.uppercase(),
                                        color = BrandBlue,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = goal.title,
                                    color = TextWhitePrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            IconButton(
                                onClick = { viewModel.deleteGoal(goal) },
                                modifier = Modifier.size(20.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = "Deletar",
                                    tint = TextGraySecondary.copy(alpha = 0.5f),
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = goal.description,
                            color = TextGraySecondary,
                            fontSize = 13.sp,
                            lineHeight = 18.sp
                        )

                        Spacer(modifier = Modifier.height(16.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Progresso: ${goal.progressPercent}%",
                                color = TextWhitePrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )

                            Row {
                                Text(
                                    text = "Avançar",
                                    color = BrandBlue,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Box(
                                    modifier = Modifier
                                        .size(24.dp)
                                        .background(BrandBlue.copy(alpha = 0.12f), CircleShape)
                                        .clickable {
                                            val newProg = (goal.progressPercent + 5).let { if (it > 100) 0 else it }
                                            viewModel.updateGoalProgress(goal, newProg)
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.KeyboardArrowUp,
                                        contentDescription = "Subir de progresso",
                                        tint = BrandBlue,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        LinearProgressIndicator(
                            progress = { goal.progressPercent / 100f },
                            color = BrandBlue,
                            trackColor = Color.White.copy(alpha = 0.05f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(CircleShape)
                        )
                    }
                }
            }
        }

        item {
            Spacer(modifier = Modifier.height(12.dp))
        }
    }

    if (showAddGoalDialog) {
        var gTitle by remember { mutableStateOf("") }
        var gDesc by remember { mutableStateOf("") }
        var gTarget by remember { mutableStateOf("Estratégia") }

        AlertDialog(
            onDismissRequest = { showAddGoalDialog = false },
            containerColor = PremiumCardBg,
            title = { Text("Adicionar Meta", color = TextWhitePrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = gTitle,
                        onValueChange = { gTitle = it },
                        label = { Text("Meta / Objetivo") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = BrandOrange,
                            unfocusedBorderColor = Color.White.copy(alpha = 0.15f),
                            focusedTextColor = TextWhitePrimary,
                            unfocusedTextColor = TextWhitePrimary,
                            focusedLabelColor = BrandOrange,
                            unfocusedLabelColor = TextGraySecondary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = gDesc,
                        onValueChange = { gDesc = it },
                        label = { Text("Métrica de Sucesso (Detalhes)") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = BrandOrange,
                            unfocusedBorderColor = Color.White.copy(alpha = 0.15f),
                            focusedTextColor = TextWhitePrimary,
                            unfocusedTextColor = TextWhitePrimary,
                            focusedLabelColor = BrandOrange,
                            unfocusedLabelColor = TextGraySecondary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = gTarget,
                        onValueChange = { gTarget = it },
                        label = { Text("Tags de Target (Mapeamento)") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = BrandOrange,
                            unfocusedBorderColor = Color.White.copy(alpha = 0.15f),
                            focusedTextColor = TextWhitePrimary,
                            unfocusedTextColor = TextWhitePrimary,
                            focusedLabelColor = BrandOrange,
                            unfocusedLabelColor = TextGraySecondary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (gTitle.isNotEmpty()) {
                            viewModel.addGoal(gTitle, gDesc, gTarget)
                        }
                        showAddGoalDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = BrandOrange)
                ) {
                    Text("Adicionar")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddGoalDialog = false }) {
                    Text("Cancelar", color = TextGraySecondary)
                }
            }
        )
    }
}

// ==========================================
// TAB 4: PROFILE SCREEN (PREFERENCES & STATS)
// ==========================================

@Composable
fun ProfileScreen(viewModel: PlannerViewModel) {
    val profile by viewModel.profile.collectAsState()

    var editName by remember { mutableStateOf("") }
    var editRole by remember { mutableStateOf("") }
    var editEmail by remember { mutableStateOf("") }
    var editPhone by remember { mutableStateOf("") }

    var isEditing by remember { mutableStateOf(false) }

    var isAiProcessingActive by remember { mutableStateOf(true) }
    var isStrictAlarmsActive by remember { mutableStateOf(false) }
    var isSoftFocusActive by remember { mutableStateOf(true) }

    LaunchedEffect(profile) {
        profile?.let {
            editName = it.name
            editRole = it.role
            editEmail = it.email
            editPhone = it.phone
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
        contentPadding = PaddingValues(top = 10.dp, bottom = 32.dp)
    ) {
        // Round Profile Avatar Container precisely as in Image 6
        item {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(100.dp)
                            .fillMaxSize()
                            .border(2.dp, BrandOrange, CircleShape)
                            .padding(4.dp)
                            .background(PremiumCardBg, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Person,
                            contentDescription = "Avatar",
                            tint = BrandOrange,
                            modifier = Modifier.size(54.dp)
                        )
                    }

                    // Floating Pencil Edit Action
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .offset(x = 36.dp, y = (4).dp)
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(Color.White)
                            .clickable { isEditing = !isEditing },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isEditing) Icons.Default.Check else Icons.Default.Edit,
                            contentDescription = "Edit Profile",
                            tint = Color.Black,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                if (isEditing) {
                    OutlinedTextField(
                        value = editName,
                        onValueChange = { editName = it },
                        label = { Text("Nome") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = BrandOrange,
                            unfocusedBorderColor = Color.White.copy(alpha = 0.15f),
                            focusedTextColor = TextWhitePrimary,
                            unfocusedTextColor = TextWhitePrimary,
                            focusedLabelColor = BrandOrange,
                            unfocusedLabelColor = TextGraySecondary
                        ),
                        modifier = Modifier
                            .fillMaxWidth(0.9f)
                            .testTag("profile_name_edit")
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = editRole,
                        onValueChange = { editRole = it },
                        label = { Text("Cargo") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = BrandOrange,
                            unfocusedBorderColor = Color.White.copy(alpha = 0.15f),
                            focusedTextColor = TextWhitePrimary,
                            unfocusedTextColor = TextWhitePrimary,
                            focusedLabelColor = BrandOrange,
                            unfocusedLabelColor = TextGraySecondary
                        ),
                        modifier = Modifier.fillMaxWidth(0.9f)
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White)
                            .clickable {
                                profile?.let {
                                    val dbProf = DbProfile().apply {
                                        id = 1
                                        name = editName
                                        role = editRole
                                        email = editEmail
                                        phone = editPhone
                                    }
                                    viewModel.saveProfile(dbProf)
                                }
                                isEditing = false
                            }
                            .padding(horizontal = 24.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = "Salvar Perfil",
                            color = Color.Black,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                } else {
                    Text(
                        text = profile?.name ?: "Anderson",
                        color = TextWhitePrimary,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = profile?.role ?: "CEO • New York",
                        color = TextGraySecondary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            modifier = Modifier
                                .background(Color.White.copy(alpha = 0.05f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(text = "CEO", color = TextWhitePrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                        Box(
                            modifier = Modifier
                                .background(Color.White.copy(alpha = 0.05f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(text = "New York", color = TextWhitePrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        // WEEKLY PRODUCTIVITY CARD STATS (Image 6 widget)
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = PremiumCardBg),
                shape = RoundedCornerShape(32.dp),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.05f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(24.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(imageVector = Icons.Default.AutoAwesome, contentDescription = "AI", tint = BrandBlue)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "INSIGHTS DE PRODUTIVIDADE",
                            color = TextWhitePrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        )
                    }
                    Spacer(modifier = Modifier.height(18.dp))
                    Text(
                        text = "Produtividade Semanal",
                        color = TextGraySecondary,
                        fontSize = 12.sp
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "94% de Alinhamento",
                            color = TextWhitePrimary,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Box(
                            modifier = Modifier
                                .background(BrandBlue.copy(alpha = 0.12f), RoundedCornerShape(20.dp))
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(text = "+4% essa semana", color = BrandBlue, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = "Zona de Foco Comprovada",
                        color = TextGraySecondary,
                        fontSize = 12.sp
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Horário de desempenho focado e profunda clareza determinado entre as 09:00 AM e 11:30 AM.",
                        color = TextWhitePrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        lineHeight = 18.sp
                    )
                }
            }
        }

        // PERSONAL DETAILS SECTION
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = PremiumCardBg),
                shape = RoundedCornerShape(32.dp),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.05f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(24.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(imageVector = Icons.Default.Info, contentDescription = "Informacoes", tint = BrandOrange)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "DADOS DE CONTATO SEGURO",
                            color = TextWhitePrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        )
                    }
                    Spacer(modifier = Modifier.height(14.dp))

                    ProfileDetailRow(label = "E-mail Executivo", value = editEmail.ifEmpty { "anderson@control.pro" })
                    ProfileDetailRow(label = "Telefone Seguro", value = editPhone.ifEmpty { "+1 (555) 019-2834" })
                }
            }
        }

        // SWITCH PREFERENCES PRESETS FOR ENGINES
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = PremiumCardBg),
                shape = RoundedCornerShape(32.dp),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.05f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 24.dp)
            ) {
                Column(modifier = Modifier.padding(24.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(imageVector = Icons.Default.Settings, contentDescription = "Engine settings", tint = TextWhitePrimary)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "PREFERÊNCIAS DE INTEGRAÇÃO",
                            color = TextWhitePrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        )
                    }
                    Spacer(modifier = Modifier.height(18.dp))

                    PreferenceRowWithSwitch(
                        label = "Sincronização de IA em Nuvem",
                        isChecked = isAiProcessingActive,
                        onCheckedChange = { isAiProcessingActive = it },
                        activeColor = BrandBlue
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    PreferenceRowWithSwitch(
                        label = "Alertas Inteligentes Ativos",
                        isChecked = isStrictAlarmsActive,
                        onCheckedChange = { isStrictAlarmsActive = it },
                        activeColor = BrandOrange
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    PreferenceRowWithSwitch(
                        label = "Filtro de Desempenho Inteligente",
                        isChecked = isSoftFocusActive,
                        onCheckedChange = { isSoftFocusActive = it },
                        activeColor = BrandBlue
                    )
                }
            }
        }
    }
}

@Composable
fun ProfileDetailRow(label: String, value: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
    ) {
        Text(text = label, color = TextGraySecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(4.dp))
        Text(text = value, color = TextWhitePrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Spacer(modifier = Modifier.height(8.dp))
        Divider(color = Color.White.copy(alpha = 0.05f))
    }
}

@Composable
fun PreferenceRowWithSwitch(
    label: String,
    isChecked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    activeColor: Color
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = TextWhitePrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium
        )
        Switch(
            checked = isChecked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = activeColor,
                checkedTrackColor = activeColor.copy(alpha = 0.5f),
                uncheckedThumbColor = TextGraySecondary,
                uncheckedTrackColor = Color.White.copy(alpha = 0.08f)
            )
        )
    }
}
