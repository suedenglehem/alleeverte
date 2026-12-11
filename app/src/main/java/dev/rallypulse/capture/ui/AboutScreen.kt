package dev.rallypulse.capture.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.rallypulse.capture.BuildConfig
import dev.rallypulse.capture.R

/**
 * "À propos" (user 2026-12-09): a pretty page presenting what AVTT does and
 * how, mirroring README.md, plus the version stamp (moved out of Paramètres):
 * "avtt b <commit>" for the baked-model APK, "avtt d <commit>" for the
 * download variant.
 */
@Composable
fun AboutScreen(nav: NavTo) {
    MaterialTheme(typography = compactTypography()) {
        Surface(Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                NavHeader(stringResource(R.string.about_title), nav)

                // Version stamp (moved here from Paramètres, user 2026-12-09).
                Text(
                    "AVTT".uppercase(),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 4.sp,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                )
                Text(
                    stringResource(R.string.about_tagline),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                )
                SectionCard(stringResource(R.string.about_sec_what)) {
                    Line(stringResource(R.string.about_what_1))
                    Line(stringResource(R.string.about_what_2))
                    Line(stringResource(R.string.about_what_3))
                    MinistralLine(stringResource(R.string.about_what_4))
                }
                SectionCard(stringResource(R.string.about_sec_how)) {
                    Line(stringResource(R.string.about_how_1))
                    Line(stringResource(R.string.about_how_2))
                    Line(stringResource(R.string.about_how_3))
                    Line(stringResource(R.string.about_how_4))
                    Line(stringResource(R.string.about_how_5), bold = true)
                }
                SectionCard(stringResource(R.string.about_sec_privacy)) {
                    Line(stringResource(R.string.about_privacy_1))
                    Line(stringResource(R.string.about_privacy_2))
                }
                Spacer(Modifier.height(4.dp))
                // Version stamp at the VERY bottom of the page (user
                // 2026-12-10), with the year appended, plus the clickable
                // "git url" label right next to it (user 2026-12-10: "it
                // should be 'git url' label which is a clickable link").
                val gitUrl = "https://github.com/suedenglehem/alleeverte"
                val uriHandler = LocalUriHandler.current
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "avtt ${BuildConfig.BUILD_VARIANT} ${BuildConfig.GIT_COMMIT}, 2026".lowercase(),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace,
                            letterSpacing = 1.sp,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "git url",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace,
                            letterSpacing = 1.sp,
                            textDecoration = TextDecoration.Underline,
                        ),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable { uriHandler.openUri(gitUrl) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
            content()
        }
    }
}

/**
 * The LiteRT-LM line with the model name as a link (user 2026-12-11: "make
 * Ministral word a link to hugging face page of Ministral"). The string marks
 * the word with pipes: "LiteRT-LM (|Ministral| sur le téléphone…)"; the
 * prefix, the link and the suffix flow as one paragraph.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MinistralLine(text: String) {
    val uriHandler = LocalUriHandler.current
    val parts = text.split("|")
    val prefix = parts.getOrNull(0).orEmpty()
    val word = parts.getOrNull(1) ?: "Ministral"
    val suffix = parts.getOrNull(2).orEmpty()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            "•",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.width(10.dp),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (prefix.isNotEmpty()) Text(prefix, style = MaterialTheme.typography.bodySmall)
            Text(
                word,
                style = MaterialTheme.typography.bodySmall.copy(
                    textDecoration = TextDecoration.Underline,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .clickable {
                        uriHandler.openUri(
                            "https://huggingface.co/litert-community/Ministral-3-3B-Reasoning-2512",
                        )
                    },
            )
            if (suffix.isNotEmpty()) Text(suffix, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Line(text: String, bold: Boolean = false) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            "•",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.width(10.dp),
        )
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = if (bold) FontWeight.Bold else null,
        )
    }
}

private typealias ColumnScope = androidx.compose.foundation.layout.ColumnScope
