package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.ui.components.TypeBadge
import com.example.ui.screens.AgentScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.InspectorScreen
import com.example.ui.screens.ToolsLabScreen
import com.example.ui.theme.ReaMobileTheme
import com.example.ui.viewmodel.ReaViewModel

private const val ROUTE_HOME = "home"
private const val ROUTE_INSPECTOR = "inspector"
private const val ROUTE_AGENT = "agent"
private const val ROUTE_LAB = "lab"

private data class NavDestination(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val tag: String
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Configure Firebase App Check with launch intent before UI or ViewModel creation.
        configureAppCheck(this, intent)

        enableEdgeToEdge()
        setContent {
            val vm: ReaViewModel = viewModel()
            val darkTheme by vm.darkTheme.collectAsStateWithLifecycle()

            ReaMobileTheme(darkTheme = darkTheme) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    ReaMobileApp(vm = vm, darkTheme = darkTheme)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReaMobileApp(
    vm: ReaViewModel,
    darkTheme: Boolean
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: ROUTE_HOME

    val reports by vm.savedReports.collectAsStateWithLifecycle()
    val activeReport by vm.activeReport.collectAsStateWithLifecycle()
    val isAnalyzing by vm.isAnalyzing.collectAsStateWithLifecycle()
    val statusBanner by vm.statusBanner.collectAsStateWithLifecycle()
    val messages by vm.chatMessages.collectAsStateWithLifecycle()
    val agentState by vm.agentState.collectAsStateWithLifecycle()
    val cliEntries by vm.cliEntries.collectAsStateWithLifecycle()
    val supabaseInput by vm.supabaseInput.collectAsStateWithLifecycle()
    val supabaseResults by vm.supabaseResults.collectAsStateWithLifecycle()
    val beforeBmp by vm.beforeBitmap.collectAsStateWithLifecycle()
    val afterBmp by vm.afterBitmap.collectAsStateWithLifecycle()
    val diffResult by vm.diffResult.collectAsStateWithLifecycle()
    val isDiffing by vm.isDiffing.collectAsStateWithLifecycle()

    var labSelectedTab by remember { mutableIntStateOf(0) }

    val navigateTo: (String) -> Unit = { route ->
        navController.navigate(route) {
            popUpTo(ROUTE_HOME) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    // Zero-permission SAF document picker for ANY file (.apk, .dex, .so, .elf, .js, .asar, .whl, .db, .romfs, etc.)
    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            vm.analyzeFileUri(uri) { navigateTo(ROUTE_INSPECTOR) }
        }
    }

    val destinations = remember {
        listOf(
            NavDestination(ROUTE_HOME, "Workbench", Icons.Filled.Home, Icons.Outlined.Home, "nav_home"),
            NavDestination(ROUTE_INSPECTOR, "Inspector", Icons.Filled.Search, Icons.Outlined.Search, "nav_inspector"),
            NavDestination(ROUTE_AGENT, "AI Agent", Icons.Filled.AutoAwesome, Icons.Outlined.AutoAwesome, "nav_agent"),
            NavDestination(ROUTE_LAB, "Tools Lab", Icons.Filled.Build, Icons.Outlined.Build, "nav_lab")
        )
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                ),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "REA Mobile",
                            style = MaterialTheme.typography.titleLarge
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        TypeBadge(label = "v7.2.0", accentColor = MaterialTheme.colorScheme.primary)
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar(
                modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars),
                containerColor = MaterialTheme.colorScheme.surface,
                tonalElevation = 0.dp
            ) {
                destinations.forEach { dest ->
                    val selected = currentRoute == dest.route
                    NavigationBarItem(
                        selected = selected,
                        onClick = { navigateTo(dest.route) },
                        modifier = Modifier.testTag(dest.tag),
                        icon = {
                            Icon(
                                imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                contentDescription = dest.label,
                                modifier = Modifier.size(22.dp)
                            )
                        },
                        label = { Text(dest.label, style = MaterialTheme.typography.labelSmall) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            selectedTextColor = MaterialTheme.colorScheme.primary,
                            indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            NavHost(
                navController = navController,
                startDestination = ROUTE_HOME
            ) {
                composable(ROUTE_HOME) {
                    HomeScreen(
                        reports = reports,
                        isAnalyzing = isAnalyzing,
                        statusBanner = statusBanner,
                        onPickFile = { filePicker.launch(arrayOf("*/*")) },
                        onRunSelfApk = { vm.runSelfApkScan { navigateTo(ROUTE_INSPECTOR) } },
                        onOpenReport = { report ->
                            vm.selectReport(report)
                            navigateTo(ROUTE_INSPECTOR)
                        },
                        onDeleteReport = { vm.deleteReport(it) },
                        onOpenLabTool = { tabIndex ->
                            labSelectedTab = tabIndex
                            navigateTo(ROUTE_LAB)
                        },
                        onOpenAgent = { navigateTo(ROUTE_AGENT) },
                        onDismissBanner = { vm.clearStatusBanner() }
                    )
                }

                composable(ROUTE_INSPECTOR) {
                    InspectorScreen(
                        report = activeReport,
                        onPickFile = { filePicker.launch(arrayOf("*/*")) },
                        onRunSelfApk = { vm.runSelfApkScan {} },
                        onAskAgentAboutReport = { navigateTo(ROUTE_AGENT) }
                    )
                }

                composable(ROUTE_AGENT) {
                    AgentScreen(
                        messages = messages,
                        agentState = agentState,
                        activeReport = activeReport,
                        onSendPrompt = { vm.askAgent(it) },
                        onRetry = { vm.retryLastAgentPrompt() },
                        onClearChat = { vm.clearAgentChat() }
                    )
                }

                composable(ROUTE_LAB) {
                    ToolsLabScreen(
                        selectedTab = labSelectedTab,
                        onSelectTab = { labSelectedTab = it },
                        doctorReport = vm.doctorReport,
                        darkTheme = darkTheme,
                        onToggleTheme = { vm.toggleTheme() },
                        onClearHistory = { vm.clearAllHistory() },
                        beforeBitmap = beforeBmp,
                        afterBitmap = afterBmp,
                        diffResult = diffResult,
                        isDiffing = isDiffing,
                        onPickBefore = { vm.loadBeforeScreenshot(it) },
                        onPickAfter = { vm.loadAfterScreenshot(it) },
                        onCompareScreenshots = { l, t, r, b -> vm.computeScreenshotDiff(l, t, r, b) },
                        supabaseInput = supabaseInput,
                        supabaseResults = supabaseResults,
                        hasActiveReport = activeReport != null,
                        onSupabaseInputChange = { vm.updateSupabaseInput(it) },
                        onRunSupabase = { vm.runSupabaseAnalysis() },
                        onLoadSupabaseFromReport = { vm.loadUrlsFromActiveReportIntoSupabase() },
                        cliEntries = cliEntries,
                        onRunCli = { vm.runCliCommand(it) },
                        onClearCli = { vm.clearCli() }
                    )
                }
            }
        }
    }
}
