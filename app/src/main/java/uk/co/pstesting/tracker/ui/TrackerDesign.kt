package uk.co.pstesting.tracker.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import uk.co.pstesting.tracker.R

internal object TrackerColours {
    val canvas = Color(0xff12151b)
    val card = Color(0xff1c212b)
    val entryCard = Color(0xff1a1f28)
    val field = Color(0xff11151c)
    val footer = Color(0xff151920)
    val line = Color(0xff39414e)
    val border = Color(0xff545e6e)
    val ink = Color(0xfff4f5fa)
    val muted = Color(0xffb5becd)
    val accent = Color(0xffaab9ff)
    val accentInk = Color(0xff131a36)
    val selected = Color(0xff282f49)
    val selectedBorder = Color(0xff6978ae)
    val mint = Color(0xff8de2bc)
    val danger = Color(0xffffb1ae)
}

private fun type(size: Int, line: Int, weight: FontWeight, spacing: Double = 0.0) =
    TextStyle(fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = spacing.sp)

private val trackerType = Typography(
    headlineLarge = type(35, 38, FontWeight.ExtraBold, -1.6),
    headlineMedium = type(28, 32, FontWeight.Bold, -0.8),
    titleLarge = type(20, 24, FontWeight.Bold, -0.6),
    titleMedium = type(17, 21, FontWeight.SemiBold, -0.4),
    bodyLarge = type(16, 23, FontWeight.Normal),
    bodyMedium = type(14, 20, FontWeight.Normal),
    bodySmall = type(13, 18, FontWeight.Normal),
    labelLarge = type(16, 20, FontWeight.SemiBold, -0.3),
    labelMedium = type(13, 17, FontWeight.SemiBold),
    labelSmall = type(12, 16, FontWeight.Medium)
)

@Composable
internal fun TrackerTheme(content: @Composable () -> Unit) {
    with(TrackerColours) {
        MaterialTheme(colorScheme = darkColorScheme(primary = accent, onPrimary = accentInk,
            primaryContainer = selected, onPrimaryContainer = ink, secondary = mint, onSecondary = canvas,
            secondaryContainer = selected, onSecondaryContainer = ink, background = canvas, onBackground = ink,
            surface = canvas, onSurface = ink, surfaceVariant = card, onSurfaceVariant = muted,
            surfaceContainer = card, surfaceContainerHigh = card, surfaceContainerHighest = card,
            outline = border, outlineVariant = line, error = danger),
            typography = trackerType, content = content)
    }
}

@Composable
internal fun TrackerIcon(@DrawableRes image: Int, description: String? = null, modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current) {
    Icon(painterResource(image), description, modifier.size(21.dp), tint = tint)
}

@Composable
internal fun TrackerHeader(backLabel: String?, enabled: Boolean, onBack: () -> Unit, onSettings: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (backLabel != null) {
            TextButton(onClick = onBack, enabled = enabled, colors = ButtonDefaults.textButtonColors(contentColor = TrackerColours.ink)) {
                TrackerIcon(R.drawable.tracker_back)
                Spacer(Modifier.width(8.dp))
                Text(backLabel)
            }
        } else {
            Row(Modifier.padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TrackerIcon(R.drawable.tracker_gym, tint = TrackerColours.accent)
                Text("Exercise Tracker", style = MaterialTheme.typography.titleMedium)
            }
        }
        Spacer(Modifier.weight(1f))
        if (onSettings != null) IconButton(onClick = onSettings) { TrackerIcon(R.drawable.tracker_gear, "Settings") }
    }
    HorizontalDivider(color = TrackerColours.line)
}

@Composable
internal fun TrackerNavigation(history: Boolean, onSelect: (Boolean) -> Unit) {
    HorizontalDivider(color = TrackerColours.line)
    Row(Modifier.fillMaxWidth().selectableGroup()) {
        listOf(false, true).forEach { tab ->
            val colour = if (tab == history) TrackerColours.accent else TrackerColours.muted
            Row(Modifier.weight(1f).selectable(selected = tab == history, role = Role.Tab, onClick = { onSelect(tab) })
                .heightIn(min = 48.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                TrackerIcon(if (tab) R.drawable.tracker_book else R.drawable.tracker_gym, modifier = Modifier.size(18.dp), tint = colour)
                Text(if (tab) "History" else "Workouts", color = colour, style = MaterialTheme.typography.labelMedium.copy(fontSize = 14.sp))
            }
        }
    }
}

@Composable
internal fun <T> ParticipantSelector(items: List<T>, selected: T?, enabled: Boolean, label: (T) -> String, onSelect: (T) -> Unit) {
    val shape = RoundedCornerShape(11.dp)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (group in items.chunked(3)) {
            Row(Modifier.fillMaxWidth().selectableGroup().clip(shape).background(Color(0xff181d25))
                .border(1.dp, TrackerColours.border, shape)) {
                for (item in group) {
                    val current = selected == item
                    Box(Modifier.weight(1f).background(if (current) TrackerColours.accent else Color.Transparent)
                        .selectable(current, enabled = enabled, role = Role.RadioButton) { onSelect(item) }
                        .heightIn(min = 48.dp).padding(4.dp), contentAlignment = Alignment.Center) {
                        Text(label(item), textAlign = TextAlign.Center, color = if (current) TrackerColours.accentInk else TrackerColours.ink,
                            style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ActionFooter(content: @Composable ColumnScope.() -> Unit) {
    HorizontalDivider(color = TrackerColours.line)
    Column(Modifier.fillMaxWidth().background(TrackerColours.footer).padding(horizontal = 16.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
}

@Composable
internal fun WorkoutButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    primary: Boolean = false, @DrawableRes icon: Int? = null, detail: String? = null, destructive: Boolean = false) {
    val ink = when { primary -> TrackerColours.accentInk; destructive -> TrackerColours.danger; else -> TrackerColours.ink }
    Button(onClick = onClick, enabled = enabled, modifier = modifier.heightIn(min = if (primary) 53.dp else 48.dp),
        shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
        border = if (primary) null else BorderStroke(1.dp, if (destructive) Color(0xff85575e) else TrackerColours.border),
        colors = ButtonDefaults.buttonColors(containerColor = when { primary -> TrackerColours.accent; detail != null -> TrackerColours.footer; else -> TrackerColours.card },
            contentColor = ink)) {
        if (icon != null) { TrackerIcon(icon); Spacer(Modifier.width(8.dp)) }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(text, textAlign = TextAlign.Center)
            if (detail != null) Text(detail, color = TrackerColours.muted, style = MaterialTheme.typography.bodySmall)
        }
    }
}
