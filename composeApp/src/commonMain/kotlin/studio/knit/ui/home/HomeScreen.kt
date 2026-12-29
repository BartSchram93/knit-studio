package studio.knit.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import studio.knit.achieve.Achievements
import studio.knit.achieve.KnitFacts
import studio.knit.companion.overallProgress
import studio.knit.companion.statusLine
import studio.knit.model.Pattern
import studio.knit.stats.dayKey
import studio.knit.stats.formatDuration
import studio.knit.stitch.StitchLibrary
import studio.knit.ui.app.LocalApp
import studio.knit.ui.app.LocalNav
import studio.knit.ui.app.PatternRowContent
import studio.knit.ui.app.PatternThumb
import studio.knit.ui.app.ProgressBar
import studio.knit.ui.app.formatDate
import studio.knit.ui.components.Card
import studio.knit.ui.components.EmptyState
import studio.knit.ui.components.Group
import studio.knit.ui.components.IconBtn
import studio.knit.ui.components.Icons
import studio.knit.ui.components.KIcon
import studio.knit.ui.components.Page
import studio.knit.ui.components.PagePadding
import studio.knit.ui.components.PrimaryButton
import studio.knit.ui.components.RowDivider
import studio.knit.ui.components.SoftButton
import studio.knit.ui.components.TextBtn
import studio.knit.ui.components.pressable
import studio.knit.ui.theme.Knit
import studio.knit.util.nowMillis

@Composable
fun HomeScreen(onSeeAll: () -> Unit) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val all by app.patterns.collectAsState()
    val library by app.library.collectAsState()
    // Read so the home screen follows new achievements and the setting.
    val achievementFacts by app.achievements.facts.collectAsState()
    val settings by app.settings.collectAsState()
    var creating by remember { mutableStateOf(false) }
    val now = remember(all) { nowMillis() }

    val active = all?.filter { !it.archived }.orEmpty()
    val knitting = active.filter { it.progress != null && it.progress?.finishedAt == null }.sortedByDescending { it.progress?.lastKnitAt ?: 0 }
    val favourites = active.filter { it.favorite }

    // The pattern on the needles gets the top of the screen; everything else is listed once.
    val current = knitting.firstOrNull()
    val otherKnitting = knitting.drop(1)
    val recent = active.filterNot { it in knitting }.take(4)
    val drafts = active.filter { it.draft && it.progress == null }.filterNot { it in recent }.take(5)

    Page("Knit Studio", actions = { IconBtn(Icons.Plus, "New pattern", { creating = true }, size = 26.dp) }) {
        if (all == null) return@Page
        if (active.isEmpty()) {
            item {
                EmptyState(
                    Icons.Yarn, "Start your first pattern",
                    "Draw a chart, write out rows, or begin from a template sized to your gauge.",
                    Modifier.padding(top = 40.dp),
                ) { PrimaryButton("New pattern", { creating = true }, icon = Icons.Plus) }
            }
            return@Page
        }

        item {
            if (current != null) {
                OnTheNeedles(current, library, now, onOpen = { nav.openPattern(current.id) }, onKnit = { nav.knit(current.id) })
            } else {
                Card(Modifier.padding(horizontal = PagePadding).padding(top = 4.dp), padding = 18.dp) {
                    Text("Nothing on the needles", style = Knit.type.title3, color = Knit.colors.label)
                    Spacer(Modifier.height(4.dp))
                    Text("Open a pattern and start knitting; it will wait for you here.", style = Knit.type.subhead, color = Knit.colors.secondaryLabel)
                    Spacer(Modifier.height(14.dp))
                    SoftButton("Choose a pattern", onSeeAll)
                }
            }
        }

        val facts = achievementFacts
        if (settings.achievements && facts != null && facts.totalRows > 0) {
            item { LevelStrip(facts, Modifier.padding(top = 12.dp)) { nav.tool("achievements") } }
        }

        if (otherKnitting.isNotEmpty()) {
            item { HomeHeading("Also on the needles") }
            item { PatternGroup(otherKnitting, library, now) { nav.openPattern(it.id) } }
        }

        if (recent.isNotEmpty()) {
            item { HomeHeading("Recently changed", action = { TextBtn("All patterns", onSeeAll) }) }
            item { PatternGroup(recent, library, now) { nav.openPattern(it.id) } }
        }

        if (favourites.isNotEmpty()) {
            item { HomeHeading("Favourites") }
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = PagePadding), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(favourites, key = { it.id }) { p ->
                        Column(Modifier.width(96.dp).pressable { nav.openPattern(p.id) }, horizontalAlignment = Alignment.CenterHorizontally) {
                            PatternThumb(p, library, 96.dp)
                            Spacer(Modifier.height(6.dp))
                            Text(p.displayName, style = Knit.type.footnote, color = Knit.colors.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        if (drafts.isNotEmpty()) {
            item { HomeHeading("Drafts") }
            item { PatternGroup(drafts, library, now) { nav.openPattern(it.id) } }
        }
    }
    if (creating) CreateSheet { creating = false }
}

/** A heading in plain words above a part of the home screen. */
@Composable
private fun HomeHeading(text: String, action: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(start = PagePadding + 4.dp, end = PagePadding, top = 26.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = Knit.type.title3, color = Knit.colors.label, modifier = Modifier.weight(1f).semantics { heading() })
        action?.invoke()
    }
}

@Composable
private fun PatternGroup(patterns: List<Pattern>, library: StitchLibrary, now: Long, onOpen: (Pattern) -> Unit) {
    Group {
        patterns.forEachIndexed { i, p ->
            if (i > 0) RowDivider(83.dp)
            PatternRowContent(p, library, now, Modifier.pressable { onOpen(p) })
        }
    }
}

/** What was knitted on this pattern today, or when it was last picked up. */
private fun activityLine(pattern: Pattern, now: Long): String {
    val progress = pattern.progress ?: return "Not started yet"
    val today = progress.days[dayKey(now)]
    if (today != null && (today.rows > 0 || today.seconds >= 60)) {
        return "Today " + listOfNotNull(
            today.rows.takeIf { it > 0 }?.let { "$it ${if (it == 1) "row" else "rows"}" },
            today.seconds.takeIf { it >= 60 }?.let { formatDuration(it) },
        ).joinToString(" · ")
    }
    val last = progress.lastKnitAt
    if (last <= 0) return "Not started yet"
    val date = formatDate(last, now)
    return "Last knitted " + if (date == "Today" || date == "Yesterday") date.lowercase() else "on $date"
}

/** The pattern on the needles: where she is, how far along, and one button to carry on. */
@Composable
private fun OnTheNeedles(pattern: Pattern, library: StitchLibrary, now: Long, onOpen: () -> Unit, onKnit: () -> Unit) {
    val status = remember(pattern, library) { statusLine(pattern, library) }
    val fraction = remember(pattern, library) { overallProgress(pattern, library) }
    Card(Modifier.padding(horizontal = PagePadding).padding(top = 4.dp), onClick = onOpen, padding = 18.dp) {
        Text("On the needles", style = Knit.type.footnote, color = Knit.colors.secondaryLabel)
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            PatternThumb(pattern, library, 64.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(pattern.displayName, style = Knit.type.title2, color = Knit.colors.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                Text(status ?: "Ready to start", style = Knit.type.subhead, color = Knit.colors.secondaryLabel, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            ProgressBar(fraction ?: 0f, Modifier.weight(1f), height = 6.dp)
            Spacer(Modifier.width(10.dp))
            Text(if (fraction != null) "${(fraction * 100).toInt()}%" else "—", style = Knit.type.footnote, color = Knit.colors.secondaryLabel)
        }
        Spacer(Modifier.height(6.dp))
        Text(activityLine(pattern, now), style = Knit.type.footnote, color = Knit.colors.secondaryLabel)
        Spacer(Modifier.height(16.dp))
        PrimaryButton("Continue knitting", onKnit, Modifier.fillMaxWidth(), icon = Icons.Play)
    }
}

/** The knitting level in one quiet row; the badges live on the achievements page. */
@Composable
private fun LevelStrip(facts: KnitFacts, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val level = remember(facts) { Achievements.level(facts) }
    Group(modifier) {
        Row(Modifier.fillMaxWidth().pressable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(34.dp).clip(CircleShape).background(Knit.colors.accentSoft), contentAlignment = Alignment.Center) {
                Text("${level.level}", style = Knit.type.headline, color = Knit.colors.accent)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Level ${level.level} · ${level.title}", style = Knit.type.subhead, color = Knit.colors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(6.dp))
                ProgressBar(level.fraction, Modifier.fillMaxWidth(), height = 4.dp)
                if (facts.currentStreak >= 2) {
                    Spacer(Modifier.height(5.dp))
                    Text("Knitted ${facts.currentStreak} days in a row", style = Knit.type.footnote, color = Knit.colors.secondaryLabel, maxLines = 1)
                }
            }
            Spacer(Modifier.width(8.dp))
            KIcon(Icons.ChevronRight, Knit.colors.tertiaryLabel, 16.dp)
        }
    }
}
