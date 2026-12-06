package com.tertiaryinfotech.tertiarycourses

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.EventBusy
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

// Favourites: courses the learner starred, one list with the website's Browse Courses page.
// Stars show only for a signed-in learner or trainer (AppViewModel.canFavourite).

const val FAVOURITES_EMPTY_TITLE = "No favourites yet"
const val FAVOURITES_EMPTY_TEXT = "Tap the star on a course to save it here."

/** Taps a star: haptic tick, optimistic toggle, and the site's message if it fails. */
@Composable
private fun rememberStarToggle(vm: AppViewModel): (Int) -> Unit {
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current.applicationContext
    return { id ->
        haptics.performHapticFeedback(if (id in vm.favouriteIds) HapticFeedbackType.ToggleOff else HapticFeedbackType.ToggleOn)
        vm.toggleFavourite(id) { msg -> Toast.makeText(context, msg, Toast.LENGTH_LONG).show() }
    }
}

/** The star on a course card or in a top bar: filled amber when on, outlined when off. */
@Composable
fun FavouriteStar(vm: AppViewModel, courseId: Int, modifier: Modifier = Modifier) {
    if (!vm.canFavourite) return
    val on = courseId in vm.favouriteIds
    val toggle = rememberStarToggle(vm)
    IconButton(onClick = { toggle(courseId) }, modifier = modifier.testTag("star-$courseId")) {
        Icon(
            if (on) Icons.Filled.Star else Icons.Filled.StarBorder,
            contentDescription = if (on) "Remove from favourites" else "Add to favourites",
            tint = if (on) Theme.star else Theme.secondaryText,
            modifier = Modifier.size(26.dp),
        )
    }
}

/** A labelled star button for the course pages: "Add to Favourites" / "Favourited". */
@Composable
fun FavouriteButton(vm: AppViewModel, courseId: Int) {
    if (!vm.canFavourite) return
    val on = courseId in vm.favouriteIds
    val toggle = rememberStarToggle(vm)
    OutlinedButton(
        onClick = { toggle(courseId) },
        border = BorderStroke(1.dp, if (on) Theme.star else Theme.cardBorder),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = Theme.ink),
        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("favouriteButton"),
    ) {
        Icon(
            if (on) Icons.Filled.Star else Icons.Filled.StarBorder, contentDescription = null,
            tint = if (on) Theme.star else Theme.accent, modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            if (on) "Favourited" else "Add to Favourites", fontSize = 16.sp, fontWeight = FontWeight.Medium,
            color = if (on) Theme.ink else Theme.accent,
        )
    }
}

/** A funding pill: amber for "Funding Expired, Renewal Pending", brand blue otherwise. */
@Composable
private fun BadgePill(label: String) {
    val warn = label.contains("expired", true) || label.contains("pending", true)
    StatusChip(label, if (warn) Theme.warning else Theme.accent)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BadgeRow(badges: List<String>) {
    if (badges.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        badges.forEach { BadgePill(it) }
    }
}

/** One starred course: cover, code, title, funding pills, duration and the next class date. */
@Composable
fun FavouriteCard(vm: AppViewModel, course: FavouriteCourse, onClick: () -> Unit) {
    InfoCard(modifier = Modifier.clickable(onClick = onClick).testTag("fav-${course.id}")) {
        Row(verticalAlignment = Alignment.Top) {
            CourseThumb(course.imageUrl)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(course.sku, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Theme.accent)
                Text(course.title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, lineHeight = 22.sp, color = Theme.ink)
            }
            FavouriteStar(vm, course.id, Modifier.padding(start = 4.dp).size(40.dp))
        }
        if (course.badges.isNotEmpty()) {
            Spacer(Modifier.size(10.dp))
            BadgeRow(course.badges)
        }
        Spacer(Modifier.size(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (course.duration.isNotEmpty()) IconLine(Icons.Filled.Schedule, course.duration, color = Theme.secondaryText, fontSize = 13, iconSize = 15.dp)
            when {
                !course.active -> IconLine(Icons.Filled.EventBusy, "No longer offered", color = Theme.secondaryText, fontSize = 13, iconSize = 15.dp)
                course.schedules.isNotEmpty() -> IconLine(
                    Icons.Filled.Event, "Next: ${course.schedules.first()}",
                    color = Theme.ink, iconTint = Theme.accent, fontSize = 13, iconSize = 15.dp,
                )
                else -> IconLine(Icons.Filled.EventBusy, "No upcoming dates yet", color = Theme.secondaryText, fontSize = 13, iconSize = 15.dp)
            }
        }
    }
}

/**
 * The favourites as list items (My Favourites, and Browse Courses' Favourites filter).
 * [query] filters by code or title.
 */
fun LazyListScope.favouriteItems(vm: AppViewModel, query: String, push: (Route) -> Unit, retry: () -> Unit) {
    val list = vm.favourites
    val error = vm.favouritesError
    val shown = list?.filter { query.isEmpty() || "${it.sku} ${it.title}".contains(query, ignoreCase = true) }
    when {
        list == null && error != null -> item { ErrorCard(error, retry) }
        list == null -> item { LoadingBox("Loading favourites…") }
        list.isEmpty() -> item {
            EmptyState(Icons.Filled.StarBorder, FAVOURITES_EMPTY_TITLE, FAVOURITES_EMPTY_TEXT)
        }
        shown.isNullOrEmpty() -> item {
            EmptyState(Icons.Filled.StarBorder, "No matching favourites", "Try a different keyword.")
        }
        else -> items(shown, key = { "fav-${it.id}" }) { course ->
            FavouriteCard(vm, course) { push(Route.FavouriteDetail(course)) }
        }
    }
}

/** My Favourites (Account, or My Profile in the learner view, > My Favourites). Reloaded each time it opens and on pull to refresh. */
@Composable
fun FavouritesScreen(vm: AppViewModel, push: (Route) -> Unit, onBack: () -> Unit) {
    LaunchedEffect(Unit) { vm.refreshFavourites() }
    val scope = rememberCoroutineScope()
    val count = vm.favourites?.size ?: 0
    ScreenScaffold(title = "My Favourites", onBack = onBack) { padding ->
        Refreshable({ vm.refreshFavourites() }, Modifier.padding(padding)) {
            LazyColumn(
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize().testTag("favouritesList"),
            ) {
                if (count > 0) item {
                    Text(
                        "$count course${if (count == 1) "" else "s"} · shared with ${Site.websiteLabel}",
                        fontSize = 12.sp, color = Theme.secondaryText, modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
                favouriteItems(vm, "", push) { scope.launch { vm.refreshFavourites() } }
            }
        }
    }
}

/** A starred course: every upcoming date, funding validity, register / direct application, and the star. */
@Composable
fun FavouriteDetailScreen(vm: AppViewModel, course: FavouriteCourse, onBack: () -> Unit) {
    val context = LocalContext.current
    ScreenScaffold(title = course.title, onBack = onBack, actions = { FavouriteStar(vm, course.id) }) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            if (course.imageUrl.isNotEmpty()) {
                RemoteImage(
                    course.imageUrl, maxPx = 1200, contentScale = ContentScale.FillWidth,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)),
                )
            }
            InfoCard {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(course.sku, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Theme.accent)
                    Text(course.title, fontSize = 22.sp, fontWeight = FontWeight.Bold, lineHeight = 28.sp, color = Theme.ink)
                    BadgeRow(course.badges)
                    HorizontalDivider(color = Theme.cardBorder)
                    LabeledValue("Course code", course.sku, fontSize = 15)
                    if (course.duration.isNotEmpty()) LabeledValue("Duration", course.duration, fontSize = 15)
                    if (course.validity.isNotEmpty()) LabeledValue("Funding validity", course.validity, fontSize = 15)
                }
            }
            InfoCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionLabel("Upcoming class dates")
                    when {
                        !course.active -> Text("This course is no longer offered.", fontSize = 15.sp, color = Theme.secondaryText)
                        course.schedules.isEmpty() -> Text("No upcoming dates yet. Check the course page for new dates.", fontSize = 15.sp, color = Theme.secondaryText)
                        else -> course.schedules.forEach { date ->
                            IconLine(Icons.Filled.Event, date, color = Theme.ink, iconTint = Theme.accent, fontSize = 15)
                        }
                    }
                }
            }
            if (course.url.isNotEmpty()) PrimaryButton("View Schedule & Register", Icons.Filled.Event) { openUrl(context, course.url) }
            if (course.directUrl.isNotEmpty()) TonalButton("Direct Application", Icons.AutoMirrored.Filled.OpenInNew) { openUrl(context, course.directUrl) }
            FavouriteButton(vm, course.id)
        }
    }
}
