package dev.rallypulse.capture.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import dev.rallypulse.capture.R

/** Main menu destinations (mock 2026-12-08: one ⚙ menu on every page). */
enum class AppPage { PLANNING, FEED, SETTINGS, ABOUT }

/** Navigation callback every screen receives from RootScreen. */
typealias NavTo = (AppPage) -> Unit

private val NavCheck = Color(0xFF2E7D32)  // the mock's green check

/**
 * The app's top-right navigation menu, per the mock (user 2026-12-08):
 * gear icon → dropdown "Planning / Messages / Paramètres", the current page
 * carrying a green check. On sub-pages the menu also offers "Retour"
 * ([onBack] non-null — user 2026-12-08: "you may add option retour where
 * necessary"); it replaces every big navigation button of the old design.
 */
@Composable
fun AppNavMenu(
    nav: NavTo,
    current: AppPage? = null,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Filled.Settings, stringResource(R.string.nav_menu))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (onBack != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.nav_menu_back), style = MaterialTheme.typography.bodyMedium) },
                    onClick = { open = false; onBack() },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.schedule_title), style = MaterialTheme.typography.bodyMedium) },
                leadingIcon = CheckIf(current == AppPage.PLANNING),
                onClick = { open = false; nav(AppPage.PLANNING) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.nav_menu_messages), style = MaterialTheme.typography.bodyMedium) },
                leadingIcon = CheckIf(current == AppPage.FEED),
                onClick = { open = false; nav(AppPage.FEED) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.bodyMedium) },
                leadingIcon = CheckIf(current == AppPage.SETTINGS),
                onClick = { open = false; nav(AppPage.SETTINGS) },
            )
            // "À propos" (user 2026-12-09): README page + version stamp.
            DropdownMenuItem(
                text = { Text(stringResource(R.string.about_title), style = MaterialTheme.typography.bodyMedium) },
                leadingIcon = CheckIf(current == AppPage.ABOUT),
                onClick = { open = false; nav(AppPage.ABOUT) },
            )
        }
    }
}

@Composable
private fun CheckIf(active: Boolean): (@Composable () -> Unit)? = if (active) {
    @Composable { Icon(Icons.Filled.CheckCircle, null, tint = NavCheck) }
} else null

/** Screen header: bold title on the left, gear nav menu on the right (mock 2026-12-08).
 *  [actions] (user 2026-12-11) sits on the title row, left of the gear — the
 *  Messages page puts its "suspendre" / "purger" buttons there. */
@Composable
fun NavHeader(
    title: String,
    nav: NavTo,
    current: AppPage? = null,
    onBack: (() -> Unit)? = null,
    actions: (@Composable () -> Unit)? = null,
) {
    Box(Modifier.fillMaxWidth()) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.CenterStart),
        )
        Row(
            modifier = Modifier.align(Alignment.CenterEnd),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (actions != null) actions()
            AppNavMenu(nav, current, onBack)
        }
    }
}
