package com.yoyo.reminder.widget

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.ImageProvider
import androidx.glance.GlanceTheme
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.yoyo.reminder.core.data.agenda.Agenda
import com.yoyo.reminder.core.data.agenda.AgendaEntry
import com.yoyo.reminder.core.data.prefs.PrefsStore
import com.yoyo.reminder.core.data.prefs.WidgetDensity
import com.yoyo.reminder.core.data.repo.Repository
import com.yoyo.reminder.core.ui.text.DateText
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.yoyo.reminder.core.data.model.AppData
import com.yoyo.reminder.core.data.prefs.Prefs
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch

@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetEntryPoint {
    fun repository(): Repository
    fun agenda(): Agenda
    fun prefs(): PrefsStore
    fun engine(): com.yoyo.reminder.core.data.platform.ReminderEngine
}

/** What the widget shows, computed once per update from the same snapshot as the home page (R43). */
private data class WidgetContent(val items: List<AgendaEntry>, val hidden: Boolean, val compact: Boolean, val text: DateText, val today: java.time.LocalDate, val now: java.time.LocalDateTime)

private fun overdue(e: AgendaEntry, now: java.time.LocalDateTime) = !e.plan.allDay && !e.plan.dateOnly && e.plan.startLocal.isBefore(now)

/**
 * Home-screen widget (R36): responsive 2×2 / 4×2 / 4×4 layouts. Content is hidden while the device is locked
 * unless the user allowed lock-screen details (R26.7). Updates are pushed on data changes, never polled.
 */
class YoyoWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    /**
     * Content is derived inside the session from live data, preferences and a minute tick. Computing it once before
     * provideContent froze the first snapshot: while the Glance session stays alive, update() only recomposes, so tasks
     * created in the app never reached the widget.
     */
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val ep = EntryPointAccessors.fromApplication(context.applicationContext, WidgetEntryPoint::class.java)
        val repo = ep.repository()
        val first = contentOf(context, ep, repo.await(), ep.prefs().current)
        val live = combine(repo.data.filterNotNull(), ep.prefs().prefs, ticker()) { data, prefs, _ -> contentOf(context, ep, data, prefs) }
        provideContent {
            val content by live.collectAsState(first)
            GlanceTheme { Body(context, content) }
        }
    }

    private fun ticker() = flow { while (true) { emit(Unit); delay(TICK_MS) } }

    private fun contentOf(context: Context, ep: WidgetEntryPoint, data: AppData, prefs: Prefs): WidgetContent {
        val repo = ep.repository()
        val zone = repo.time.zone()
        val now = repo.time.now().atZone(zone).toLocalDateTime()
        val all = ep.agenda().dayEntries(data, now.toLocalDate(), zone)
            .filter { it.event == null || prefs.widgetListId == null || it.event!!.event.listId == prefs.widgetListId }
            .filter { !it.done && !it.plan.cancelled }
            // Same set as the home page's "今天要做": an unfinished task stays after its time (shown as overdue) until it is done.
            // The widget used to drop every timed item whose time had passed, so a task created and tested after its time
            // never showed. A course or holiday that is over is not a to-do and leaves.
            .filter { e -> e.plan.allDay || e.plan.dateOnly || !e.plan.startLocal.isBefore(now) || e.event != null }
            // Coming timed items lead, then overdue tasks, then untimed / all-day tasks; holidays and solar terms last.
            .sortedWith(compareBy({ it.holiday != null }, { it.plan.allDay || it.plan.dateOnly }, { overdue(it, now) }, { it.plan.startLocal }))
        val upcoming = all
        val locked = context.getSystemService(KeyguardManager::class.java).isDeviceLocked
        return WidgetContent(upcoming, locked && !prefs.lockScreenDetails, prefs.widgetDensity == WidgetDensity.COMPACT, DateText(context.resources), now.toLocalDate(), now)
    }

    companion object {
        private val SMALL = DpSize(110.dp, 110.dp)
        private val MEDIUM = DpSize(250.dp, 110.dp)
        private val LARGE = DpSize(250.dp, 250.dp)
        private const val MEDIUM_ITEMS = 2
        private const val LARGE_ITEMS = 5
        /** Header, "下一条" and the "查看全部" line take about this much of a narrow widget; each item row about [NARROW_ROW]. */
        private val NARROW_CHROME = 72.dp
        private val NARROW_ROW = 22.dp

        /** Starts pushing updates on every committed data change and preference change (R36). */
        fun observe(context: Context, scope: CoroutineScope) {
            val ep = EntryPointAccessors.fromApplication(context.applicationContext, WidgetEntryPoint::class.java)
            scope.launch {
                @OptIn(kotlinx.coroutines.FlowPreview::class)
                // A reminder firing (engine state) also refreshes, so "下一条" / "已过" roll over at item times even with no edits.
                combine(ep.repository().changes.let { c -> kotlinx.coroutines.flow.merge(c, kotlinx.coroutines.flow.flowOf(Unit)) }, ep.prefs().prefs, ep.engine().state) { _, _, _ -> }
                    .debounce(UPDATE_DEBOUNCE_MS)
                    .collect { if (GlanceAppWidgetManager(context).getGlanceIds(YoyoWidget::class.java).isNotEmpty()) YoyoWidget().updateAll(context) }
            }
        }

        private const val UPDATE_DEBOUNCE_MS = 500L
        private const val TICK_MS = 60_000L
    }

    @Composable
    private fun Body(context: Context, c: WidgetContent) {
        val size = LocalSize.current
        val open = actionStartActivity(Intent(Intent.ACTION_VIEW, Uri.parse("yoyo://today")).setPackage(context.packageName))
        val add = actionStartActivity(Intent(Intent.ACTION_VIEW, Uri.parse("yoyo://new")).setPackage(context.packageName))
        val pad = if (c.compact) 8.dp else 12.dp
        Column(
            GlanceModifier.fillMaxSize().background(ImageProvider(R.drawable.widget_glass)).cornerRadius(24.dp).padding(pad).clickable(open),
        ) {
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(c.text.mdw(c.today), style = TextStyle(fontWeight = FontWeight.Bold, color = GlanceTheme.colors.onSurface), modifier = GlanceModifier.defaultWeight())
                Text(context.getString(R.string.wg_add), style = TextStyle(color = GlanceTheme.colors.primary, fontWeight = FontWeight.Medium), modifier = GlanceModifier.clickable(add).padding(4.dp))
            }
            Spacer(GlanceModifier.height(4.dp))
            when {
                c.hidden -> Text(context.getString(R.string.wg_locked), style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant))
                c.items.isEmpty() -> Text(context.getString(R.string.wg_empty), style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant))
                size.width < MEDIUM.width -> {
                    // Narrow: the next item, plus as many more as the height allows (a 2×2 cell fits three).
                    val max = ((size.height - NARROW_CHROME) / NARROW_ROW).toInt().coerceIn(1, LARGE_ITEMS)
                    val first = c.items.first()
                    val head = if (first.holiday == null && !first.plan.allDay && !first.plan.dateOnly && !overdue(first, c.now)) context.getString(R.string.wg_next) else context.getString(R.string.wg_today_count, c.items.size)
                    Text(head, style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant))
                    c.items.take(max).forEach { Item(context, c, it) }
                    if (c.items.size > max) Text(context.getString(R.string.wg_more, c.items.size), style = TextStyle(color = GlanceTheme.colors.primary))
                }
                else -> {
                    val max = if (size.height < LARGE.height) MEDIUM_ITEMS else LARGE_ITEMS
                    Text(context.getString(R.string.wg_today_count, c.items.size), style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant))
                    c.items.take(max).forEach { Item(context, c, it) }
                    if (c.items.size > max) Text(context.getString(R.string.wg_more, c.items.size), style = TextStyle(color = GlanceTheme.colors.primary))
                }
            }
        }
    }

    @Composable
    private fun Item(context: Context, c: WidgetContent, e: AgendaEntry) {
        val p = e.plan
        val time = when {
            p.allDay -> context.getString(R.string.wg_all_day)
            p.dateOnly -> context.getString(R.string.wg_untimed)
            overdue(e, c.now) -> context.getString(R.string.wg_overdue, c.text.time(p.startLocal))
            else -> c.text.time(p.startLocal)
        }
        Row(GlanceModifier.fillMaxWidth().padding(vertical = if (c.compact) 1.dp else 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(time, style = TextStyle(color = if (overdue(e, c.now)) GlanceTheme.colors.error else GlanceTheme.colors.primary, fontWeight = FontWeight.Medium))
            Spacer(GlanceModifier.width(8.dp))
            Text(p.title + (e.course?.location?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""), style = TextStyle(color = GlanceTheme.colors.onSurface), maxLines = 1)
        }
    }
}

class YoyoWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = YoyoWidget()
}
