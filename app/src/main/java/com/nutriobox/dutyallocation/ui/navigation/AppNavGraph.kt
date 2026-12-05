package com.nutriobox.dutyallocation.ui.navigation

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.nutriobox.dutyallocation.DutyApp
import com.nutriobox.dutyallocation.data.auth.User
import com.nutriobox.dutyallocation.ui.admin.EmployeeAdminScreen
import com.nutriobox.dutyallocation.ui.admin.EmployeeAdminViewModel
import com.nutriobox.dutyallocation.ui.admin.UserAdminScreen
import com.nutriobox.dutyallocation.ui.admin.UserAdminViewModel
import com.nutriobox.dutyallocation.ui.allocate.AllocateScreen
import com.nutriobox.dutyallocation.ui.allocate.AllocateViewModel
import com.nutriobox.dutyallocation.ui.auth.LoginScreen
import com.nutriobox.dutyallocation.ui.auth.LoginViewModel
import com.nutriobox.dutyallocation.ui.breaks.BreakHomeScreen
import com.nutriobox.dutyallocation.ui.breaks.BreakViewModel
import com.nutriobox.dutyallocation.ui.home.HomeScreen
import androidx.compose.runtime.collectAsState
import com.nutriobox.dutyallocation.data.stock.StockCore
import com.nutriobox.dutyallocation.ui.outlet.OutletAttendanceScreen
import com.nutriobox.dutyallocation.ui.outlet.OutletViewModel
import com.nutriobox.dutyallocation.ui.ops.OpsHomeScreen
import com.nutriobox.dutyallocation.ui.pmr.PlanScreen
import com.nutriobox.dutyallocation.ui.pmr.PmrHomeScreen
import com.nutriobox.dutyallocation.ui.pmr.SubmittedScreen
import com.nutriobox.dutyallocation.ui.stock.ProductionTrackingScreen
import com.nutriobox.dutyallocation.ui.stock.StockHomeScreen
import com.nutriobox.dutyallocation.ui.stock.StockIssueHubScreen
import com.nutriobox.dutyallocation.ui.stock.StockIssueSummaryScreen
import com.nutriobox.dutyallocation.ui.stock.StockIssueScreen
import com.nutriobox.dutyallocation.ui.stock.StockReportScreen
import com.nutriobox.dutyallocation.ui.stock.ValidationSettingsScreen
import com.nutriobox.dutyallocation.ui.view.ViewDepartmentsScreen
import com.nutriobox.dutyallocation.ui.view.ViewDepartmentsViewModel

object Routes {
    const val OPS_HOME = "ops_home"
    const val DUTY_HOME = "duty_home"
    const val ALLOCATE = "allocate"
    const val VIEW = "view"
    const val BREAK_HOME = "break_home"
    const val USER_ADMIN = "user_admin"
    const val EMPLOYEE_ADMIN = "employee_admin"
    const val OUTLET = "outlet"
    const val STOCK_HOME = "stock_home"
    const val STOCK_ISSUE = "stock_issue_screen"
    const val STOCK_ISSUE_PENDING = "stock_issue_pending"
    const val STOCK_ISSUE_SUBMITTED = "stock_issue_submitted"
    const val STOCK_ISSUE_SUMMARY = "stock_issue_summary"
    const val STOCK_REPORT = "stock_report"
    const val STOCK_SETTINGS = "stock_settings"
    const val PMR_HOME = "pmr_home"
    const val PMR_PLAN = "pmr_plan"
    const val PMR_SUBMITTED = "pmr_submitted"
    const val PRODUCTION_TRACKING = "production_tracking_screen"
}

@Composable
fun AppNavGraph() {
    val app = LocalContext.current.applicationContext as DutyApp
    val user by app.authRepository.currentUser.collectAsStateWithLifecycle()

    Crossfade(targetState = user, label = "auth") { current ->
        if (current == null) {
            val vm: LoginViewModel = viewModel(factory = LoginViewModel.factory(app))
            LoginScreen(viewModel = vm)
        } else {
            SignedInGraph(
                app = app,
                user = current,
                onLogout = { app.authRepository.logout() }
            )
        }
    }
}

@Composable
private fun SignedInGraph(
    app: DutyApp,
    user: User,
    onLogout: () -> Unit
) {
    val navController = rememberNavController()

    // Keep app access live without a re-login: re-read the signed-in user's
    // allowed apps every 15s (and sign out if the account was removed).
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(15_000)
            app.authRepository.refreshSession()
        }
    }

    NavHost(
        navController = navController,
        startDestination = Routes.OPS_HOME,
        enterTransition = { fadeIn(tween(220)) + slideInHorizontally(tween(220)) { it / 16 } },
        exitTransition = { fadeOut(tween(150)) },
        popEnterTransition = { fadeIn(tween(220)) },
        popExitTransition = { fadeOut(tween(150)) + slideOutHorizontally(tween(150)) { it / 16 } }
    ) {
        composable(Routes.OPS_HOME) {
            // Admins always see the combined "Sukhna Job & Issuance" tile; non-admins get it
            // per-user from Supabase. Legacy "stock_issue"/"pmr" grants map to the merged key.
            val legacy = user.allowedAppKeys
            val merged = if (legacy.any { it == "job_issuance" || it == "stock_issue" || it == "pmr" }) legacy + "job_issuance" else legacy
            OpsHomeScreen(
                userName = user.displayName,
                allowedKeys = if (user.isAdmin) merged + setOf("job_issuance", "production_tracking") else merged,
                onOpenModule = { route -> navController.navigate(route) },
                onLogout = onLogout
            )
        }
        composable(Routes.DUTY_HOME) {
            HomeScreen(
                onAllocate = { navController.navigate(Routes.ALLOCATE) },
                onView = { navController.navigate(Routes.VIEW) },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Routes.ALLOCATE) {
            val vm: AllocateViewModel = viewModel(factory = AllocateViewModel.factory(app))
            AllocateScreen(viewModel = vm, onBack = { navController.popBackStack() })
        }
        composable(Routes.VIEW) {
            val vm: ViewDepartmentsViewModel = viewModel(factory = ViewDepartmentsViewModel.factory(app))
            ViewDepartmentsScreen(viewModel = vm, onBack = { navController.popBackStack() })
        }
        composable(Routes.BREAK_HOME) {
            val vm: BreakViewModel = viewModel(factory = BreakViewModel.factory(app))
            BreakHomeScreen(viewModel = vm, isAdmin = user.isAdmin, onBack = { navController.popBackStack() })
        }
        composable(Routes.USER_ADMIN) {
            val vm: UserAdminViewModel = viewModel(factory = UserAdminViewModel.factory(app))
            UserAdminScreen(viewModel = vm, onBack = { navController.popBackStack() })
        }
        composable(Routes.OUTLET) {
            val vm: OutletViewModel = viewModel(factory = OutletViewModel.factory(app))
            OutletAttendanceScreen(viewModel = vm, onBack = { navController.popBackStack() })
        }
        composable(Routes.EMPLOYEE_ADMIN) {
            val vm: EmployeeAdminViewModel = viewModel(factory = EmployeeAdminViewModel.factory(app))
            EmployeeAdminScreen(viewModel = vm, onBack = { navController.popBackStack() })
        }
        composable(Routes.STOCK_HOME) {
            val cfg by app.stockRepository.config.collectAsState()
            StockHomeScreen(
                rules = StockCore.effectiveRules(cfg),
                isAdmin = user.isAdmin,
                onIssue = { navController.navigate(Routes.STOCK_ISSUE) },
                onPlan = { navController.navigate(Routes.PMR_PLAN) },
                onSubmitted = { navController.navigate(Routes.PMR_SUBMITTED) },
                onReport = { navController.navigate(Routes.STOCK_REPORT) },
                onSettings = { navController.navigate(Routes.STOCK_SETTINGS) },
                onBack = { navController.popBackStack() },
            )
        }
        composable(Routes.STOCK_ISSUE) {
            StockIssueHubScreen(
                onPending = { navController.navigate(Routes.STOCK_ISSUE_PENDING) },
                onSubmitted = { navController.navigate(Routes.STOCK_ISSUE_SUBMITTED) },
                onSummary = { navController.navigate(Routes.STOCK_ISSUE_SUMMARY) },
                onBack = { navController.popBackStack() },
            )
        }
        composable(Routes.STOCK_ISSUE_SUMMARY) { StockIssueSummaryScreen(repo = app.stockRepository, onBack = { navController.popBackStack() }) }
        composable(Routes.STOCK_ISSUE_PENDING) { StockIssueScreen(repo = app.stockRepository, operator = user.displayName, submittedMode = false, onBack = { navController.popBackStack() }) }
        composable(Routes.STOCK_ISSUE_SUBMITTED) { StockIssueScreen(repo = app.stockRepository, operator = user.displayName, submittedMode = true, onBack = { navController.popBackStack() }) }
        composable(Routes.STOCK_REPORT) { StockReportScreen(repo = app.stockRepository, onBack = { navController.popBackStack() }) }
        composable(Routes.PRODUCTION_TRACKING) { ProductionTrackingScreen(repo = app.stockRepository, onBack = { navController.popBackStack() }) }
        composable(Routes.STOCK_SETTINGS) { ValidationSettingsScreen(repo = app.stockRepository, isAdmin = user.isAdmin, onBack = { navController.popBackStack() }) }
        composable(Routes.PMR_HOME) {
            PmrHomeScreen(
                onPlan = { navController.navigate(Routes.PMR_PLAN) },
                onSubmitted = { navController.navigate(Routes.PMR_SUBMITTED) },
                onBack = { navController.popBackStack() },
            )
        }
        composable(Routes.PMR_PLAN) { PlanScreen(repo = app.pmrRepository, operator = user.displayName, onBack = { navController.popBackStack() }) }
        composable(Routes.PMR_SUBMITTED) { SubmittedScreen(repo = app.pmrRepository, onBack = { navController.popBackStack() }) }
    }
}
