package com.example.ui.viewmodel

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.PreferencesStore
import com.example.data.local.ReaDatabase
import com.example.data.repository.AiAgentRepository
import com.example.data.repository.ReaRepository
import com.example.domain.engine.CliCommandEngine
import com.example.domain.engine.ScreenshotDiffEngine
import com.example.domain.engine.SupabaseAnalyzer
import com.example.domain.model.AgentUiState
import com.example.domain.model.AnalysisReport
import com.example.domain.model.ChatMessage
import com.example.domain.model.CliEntry
import com.example.domain.model.DeviceDoctorReport
import com.example.domain.model.ScreenshotDiffResult
import com.example.domain.model.SupabaseEndpoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "ReaViewModel"

class ReaViewModel(application: Application) : AndroidViewModel(application) {

    private val db = ReaDatabase.getInstance(application)
    private val prefs = PreferencesStore(application)
    private val repository = ReaRepository(application, db.reaDao())
    private val aiRepository = AiAgentRepository()

    val savedReports: StateFlow<List<AnalysisReport>> = repository.reportsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val chatMessages: StateFlow<List<ChatMessage>> = repository.chatMessagesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _activeReport = MutableStateFlow<AnalysisReport?>(null)
    val activeReport: StateFlow<AnalysisReport?> = _activeReport.asStateFlow()

    private val _isAnalyzing = MutableStateFlow(false)
    val isAnalyzing: StateFlow<Boolean> = _isAnalyzing.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _darkTheme = MutableStateFlow(prefs.isDarkTheme())
    val darkTheme: StateFlow<Boolean> = _darkTheme.asStateFlow()

    private val _agentState = MutableStateFlow<AgentUiState>(AgentUiState.Idle)
    val agentState: StateFlow<AgentUiState> = _agentState.asStateFlow()

    private val _lastUserPrompt = MutableStateFlow<String?>(null)

    private val _cliEntries = MutableStateFlow(
        listOf(
            CliEntry(
                command = "rea doctor",
                output = CliCommandEngine.execute("rea doctor", null, emptyList(), repository.getDeviceDoctor()).first
            )
        )
    )
    val cliEntries: StateFlow<List<CliEntry>> = _cliEntries.asStateFlow()

    private val _supabaseResults = MutableStateFlow<List<SupabaseEndpoint>>(emptyList())
    val supabaseResults: StateFlow<List<SupabaseEndpoint>> = _supabaseResults.asStateFlow()

    private val _supabaseInput = MutableStateFlow("")
    val supabaseInput: StateFlow<String> = _supabaseInput.asStateFlow()

    private val _beforeBitmap = MutableStateFlow<Bitmap?>(null)
    val beforeBitmap: StateFlow<Bitmap?> = _beforeBitmap.asStateFlow()

    private val _afterBitmap = MutableStateFlow<Bitmap?>(null)
    val afterBitmap: StateFlow<Bitmap?> = _afterBitmap.asStateFlow()

    private val _diffResult = MutableStateFlow<ScreenshotDiffResult?>(null)
    val diffResult: StateFlow<ScreenshotDiffResult?> = _diffResult.asStateFlow()

    private val _isDiffing = MutableStateFlow(false)
    val isDiffing: StateFlow<Boolean> = _isDiffing.asStateFlow()

    val doctorReport: DeviceDoctorReport by lazy { repository.getDeviceDoctor() }

    fun toggleTheme() {
        val next = !_darkTheme.value
        _darkTheme.value = next
        prefs.setDarkTheme(next)
    }

    fun clearStatusBanner() {
        _statusBanner.value = null
    }

    fun selectReport(report: AnalysisReport) {
        _activeReport.value = report
    }

    fun analyzeFileUri(uri: Uri, onComplete: () -> Unit) {
        viewModelScope.launch {
            _isAnalyzing.value = true
            _statusBanner.value = null
            try {
                val report = repository.analyzeUri(uri)
                _activeReport.value = report
                _statusBanner.value = "Analyzed ${report.fileName} (${report.evidence.size} evidence items)"
                onComplete()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "File analysis failed", e)
                _statusBanner.value = "Analysis error: ${e.localizedMessage ?: "Unable to read file"}"
            } finally {
                _isAnalyzing.value = false
            }
        }
    }

    fun runSelfApkScan(onComplete: () -> Unit) {
        viewModelScope.launch {
            _isAnalyzing.value = true
            _statusBanner.value = null
            try {
                val report = repository.analyzeSelfApk()
                _activeReport.value = report
                _statusBanner.value = "Self-APK inspected: ${report.fileName}"
                onComplete()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Self-APK inspection failed", e)
                _statusBanner.value = "Self-APK scan failed: ${e.localizedMessage}"
            } finally {
                _isAnalyzing.value = false
            }
        }
    }

    fun deleteReport(id: String) {
        viewModelScope.launch {
            repository.deleteReport(id)
            if (_activeReport.value?.id == id) {
                _activeReport.value = null
            }
        }
    }

    fun clearAllHistory() {
        viewModelScope.launch {
            repository.clearAllReports()
            _activeReport.value = null
            _statusBanner.value = "Local history cleared"
        }
    }

    // --- AI Reverse Engineering Agent (Firebase AI Logic) ---
    fun askAgent(promptText: String) {
        val clean = promptText.trim()
        if (clean.isEmpty()) return
        if (_agentState.value is AgentUiState.Loading || _agentState.value is AgentUiState.Streaming) return

        _lastUserPrompt.value = clean
        val report = _activeReport.value
        val previousHistory = chatMessages.value

        viewModelScope.launch {
            val userMsg = ChatMessage(
                role = "user",
                content = clean,
                reportName = report?.fileName
            )
            repository.saveChatMessage(userMsg)
            _agentState.value = AgentUiState.Loading

            try {
                val fullReply = aiRepository.streamReply(
                    history = previousHistory,
                    userQuestion = clean,
                    activeReport = report,
                    onChunk = { accumulated ->
                        _agentState.value = AgentUiState.Streaming(accumulated)
                    }
                )
                if (fullReply.isNotBlank()) {
                    repository.saveChatMessage(
                        ChatMessage(
                            role = "model",
                            content = fullReply,
                            reportName = report?.fileName
                        )
                    )
                    _agentState.value = AgentUiState.Success(fullReply)
                } else {
                    _agentState.value = AgentUiState.Error("Agent returned an empty response.")
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "AI agent timed out", e)
                _agentState.value = AgentUiState.Error("Request timed out. Tap Retry to try again.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "AI agent call failed", e)
                _agentState.value = AgentUiState.Error(e.localizedMessage ?: "AI agent request failed.")
            }
        }
    }

    fun retryLastAgentPrompt() {
        _lastUserPrompt.value?.let { askAgent(it) }
    }

    fun clearAgentChat() {
        viewModelScope.launch {
            repository.clearChat()
            _agentState.value = AgentUiState.Idle
        }
    }

    // --- CLI Runner ---
    fun runCliCommand(command: String) {
        val clean = command.trim()
        if (clean.isEmpty()) return
        val (out, isErr) = CliCommandEngine.execute(
            rawCommand = clean,
            activeReport = _activeReport.value,
            allReports = savedReports.value,
            doctor = doctorReport
        )
        _cliEntries.value = _cliEntries.value + CliEntry(
            command = clean,
            output = out,
            isError = isErr
        )
    }

    fun clearCli() {
        _cliEntries.value = emptyList()
    }

    // --- Supabase & PostgREST Inspector ---
    fun updateSupabaseInput(value: String) {
        _supabaseInput.value = value
    }

    fun runSupabaseAnalysis(overrideInput: String? = null) {
        val source = overrideInput ?: _supabaseInput.value
        if (overrideInput != null) _supabaseInput.value = overrideInput
        _supabaseResults.value = SupabaseAnalyzer.analyze(source)
    }

    fun loadUrlsFromActiveReportIntoSupabase() {
        val report = _activeReport.value ?: return
        val joined = (report.detectedUrls + report.extractedStrings.filter { it.contains("supabase", true) || it.contains("/rest/v1", true) })
            .distinct()
            .joinToString("\n")
        _supabaseInput.value = joined
        _supabaseResults.value = SupabaseAnalyzer.analyze(joined)
    }

    // --- Screenshot Region Diff ---
    fun loadBeforeScreenshot(uri: Uri) {
        viewModelScope.launch {
            decodeScaledBitmap(uri)?.let {
                _beforeBitmap.value = it
                _diffResult.value = null
            }
        }
    }

    fun loadAfterScreenshot(uri: Uri) {
        viewModelScope.launch {
            decodeScaledBitmap(uri)?.let {
                _afterBitmap.value = it
                _diffResult.value = null
            }
        }
    }

    fun computeScreenshotDiff(
        leftPct: Float,
        topPct: Float,
        rightPct: Float,
        bottomPct: Float,
        threshold: Int = 24
    ) {
        val bmpA = _beforeBitmap.value ?: return
        val bmpB = _afterBitmap.value ?: return
        viewModelScope.launch {
            _isDiffing.value = true
            try {
                val res = withContext(Dispatchers.Default) {
                    ScreenshotDiffEngine.compareRegions(bmpA, bmpB, leftPct, topPct, rightPct, bottomPct, threshold)
                }
                _diffResult.value = res
            } finally {
                _isDiffing.value = false
            }
        }
    }

    private suspend fun decodeScaledBitmap(uri: Uri): Bitmap? = withContext(Dispatchers.IO) {
        try {
            val resolver = getApplication<Application>().contentResolver
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            val maxDim = 960
            var sample = 1
            while (opts.outWidth / sample > maxDim || opts.outHeight / sample > maxDim) {
                sample *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
        } catch (e: Exception) {
            Log.e(TAG, "Bitmap decode failed", e)
            null
        }
    }
}
