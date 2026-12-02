package com.nutriobox.dutyallocation.ui.ops

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Assignment
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.ManageAccounts
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Timer
import androidx.compose.ui.graphics.vector.ImageVector
import com.nutriobox.dutyallocation.ui.navigation.Routes

/**
 * An application that appears as a tile in the Sukhna Ops hub. Add a new app by
 * adding an entry here (and its navigation route). Duty Allocation is the first.
 */
enum class AppModule(
    val key: String,
    val title: String,
    val subtitle: String,
    val route: String,
    val icon: ImageVector
) {
    DUTY_ALLOCATION(
        key = "duty_allocation",
        title = "Duty Allocation",
        subtitle = "Assign present workers to duty lines",
        route = Routes.DUTY_HOME,
        icon = Icons.AutoMirrored.Filled.Assignment
    ),
    WASHROOM_BREAK(
        key = "washroom_break",
        title = "Washroom Break",
        subtitle = "Monitor break timings & durations",
        route = Routes.BREAK_HOME,
        icon = Icons.Filled.Timer
    ),
    EMPLOYEE_ADMIN(
        key = "employees",
        title = "Employees",
        subtitle = "Add or remove workers",
        route = Routes.EMPLOYEE_ADMIN,
        icon = Icons.Filled.Groups
    ),
    USER_ADMIN(
        key = "user_admin",
        title = "User Management",
        subtitle = "Create and manage who can log in",
        route = Routes.USER_ADMIN,
        icon = Icons.Filled.ManageAccounts
    ),
    OUTLET_ATTENDANCE(
        key = "outlet_attendance",
        title = "Outlet Attendance",
        subtitle = "Staff attendance at your outlets",
        route = Routes.OUTLET,
        icon = Icons.Filled.Place
    ),
    JOB_ISSUANCE(
        key = "job_issuance",
        title = "Sukhna Job & Issuance",
        subtitle = "Plan jobs, submit PMRs & issue stock",
        route = Routes.STOCK_HOME,
        icon = Icons.Filled.Inventory2
    ),
    PRODUCTION_TRACKING(
        key = "production_tracking",
        title = "Sukhna Production Tracking",
        subtitle = "Stage-1 input, ideal & pending by job",
        route = Routes.PRODUCTION_TRACKING,
        icon = Icons.Filled.Insights
    )
}
