package dev.astatin3.ma.gallery.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import dev.astatin3.ma.gallery.R
import dev.astatin3.ma.gallery.domain.Grouping
import kotlinx.datetime.LocalDate
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * A timeline section heading: a day, a month, or a year in the user's locale.
 *
 * Day headings collapse to Today / Yesterday relative to [todayMs] so the
 * preview and the running app use the same fixed point instead of reading the
 * wall clock inside the composable.
 */
@Composable
fun LibrarySectionHeader(
    sectionKey: Long,
    grouping: Grouping,
    todayMs: Long,
    zoneOffsetSeconds: Int,
    modifier: Modifier = Modifier,
) {
    val zone = ZoneOffset.ofTotalSeconds(zoneOffsetSeconds)
    val date = Instant.ofEpochMilli(sectionKey).atOffset(zone).toLocalDate()
    val today = Instant.ofEpochMilli(todayMs).atOffset(zone).toLocalDate()
    val locale = Locale.getDefault()
    val label =
        when (grouping) {
            Grouping.ALL ->
                when (date) {
                    today -> stringResource(R.string.today)
                    today.minusDays(1) -> stringResource(R.string.yesterday)
                    else -> DateString.dateLong(date.toKotlinDate(), locale)
                }
            Grouping.MONTHS -> DateTimeFormatter.ofPattern("LLLL yyyy", locale).format(date)
            Grouping.YEARS -> date.year.toString()
        }
    Text(
        text = label,
        modifier = modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
    )
}

private fun java.time.LocalDate.toKotlinDate(): LocalDate = LocalDate(year, monthValue, dayOfMonth)
