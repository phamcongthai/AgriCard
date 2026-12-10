package vn.agricard.mobile

import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.SpannableString
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

internal fun employeeServer(context: Context): String {
    val deployed = context.dataDir.resolve("employee-server")
    val server = if (deployed.isFile) deployed.readText().trim()
        else context.getSharedPreferences("MainActivity", Context.MODE_PRIVATE).getString("server", null)
    return server?.takeIf { it.isNotBlank() } ?: "http://10.0.2.2:8180"
}

internal data class WidgetAccess(val server: String, val user: Long, val grant: String) {
    val owner: String get() = "$server#$user"
}

class SensorWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        schedule(context)
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
        // Android 12+ launchers choose between the supplied layouts on their own.
        if (Build.VERSION.SDK_INT < 31) schedule(context)
    }

    override fun onDeleted(context: Context, ids: IntArray) {
        val edit = prefs(context).edit()
        for (id in ids) edit.remove("owner.$id").remove("area.$id")
        edit.apply()
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            REFRESH -> schedule(context)
            PINNED -> {
                val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1)
                val access = access(context)
                if (access != null && access.owner == intent.getStringExtra("owner")) {
                    bind(context, id, access, intent.getLongExtra("area", 0))
                    schedule(context)
                }
            }
            else -> super.onReceive(context, intent)
        }
    }

    companion object {
        internal const val OPEN = "vn.agricard.mobile.widget.OPEN"
        internal const val CHOOSE = "vn.agricard.mobile.widget.CHOOSE"
        private const val REFRESH = "vn.agricard.mobile.widget.REFRESH"
        private const val PINNED = "vn.agricard.mobile.widget.PINNED"
        private const val JOB = 8271
        internal var revision = 0L
            private set
        private val stamp = DateTimeFormatter.ofPattern("HH:mm · dd/MM")
        private val compactSize = SizeF(216f, 168f)
        private val fullSize = SizeF(250f, 240f)
        private val metrics = mapOf("TEMP" to R.id.widget_temp, "SOIL" to R.id.widget_soil,
            "HUMIDITY" to R.id.widget_humidity, "LIGHT" to R.id.widget_light)
        private fun prefs(c: Context) = c.getSharedPreferences("sensor-widgets", Context.MODE_PRIVATE)
        private fun ids(c: Context) = AppWidgetManager.getInstance(c).getAppWidgetIds(ComponentName(c, SensorWidget::class.java))
        internal fun owns(c: Context, id: Int) = id in ids(c)

        internal fun access(c: Context): WidgetAccess? {
            val p = prefs(c)
            val grant = p.getString("grant", null) ?: return null
            val server = p.getString("server", null) ?: return null
            if (server != employeeServer(c)) return null
            return WidgetAccess(server, p.getLong("user", 0), grant)
        }

        internal fun signedIn(c: Context, server: String, result: JSONObject) {
            prefs(c).edit().remove("grant").apply {
                if (result.has("widgetAccess")) putString("grant", result.getString("widgetAccess"))
                putString("server", server)
                putLong("user", result.optLong("userId"))
            }.apply()
            render(c)
        }

        internal fun signedOut(c: Context) {
            prefs(c).edit().remove("grant").apply()
            render(c)
        }

        internal fun selectedArea(c: Context, id: Int, access: WidgetAccess): Long {
            val p = prefs(c)
            return if (p.getString("owner.$id", null) == access.owner) p.getLong("area.$id", 0) else 0
        }

        internal fun bind(c: Context, id: Int, access: WidgetAccess, area: Long) {
            if (area > 0 && owns(c, id)) prefs(c).edit()
                .putString("owner.$id", access.owner).putLong("area.$id", area).apply()
        }

        internal fun pin(c: Context, area: Long, access: WidgetAccess): Boolean {
            val manager = AppWidgetManager.getInstance(c)
            if (!manager.isRequestPinAppWidgetSupported) return false
            val receiver = Intent(c, SensorWidget::class.java).setAction(PINNED)
                .setData(Uri.parse("agricard:pin/" + UUID.randomUUID()))
                .putExtra("owner", access.owner).putExtra("area", area)
            val flags = PendingIntent.FLAG_ONE_SHOT or
                (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            return manager.requestPinAppWidget(ComponentName(c, SensorWidget::class.java), null,
                PendingIntent.getBroadcast(c, 0, receiver, flags))
        }

        private fun launch(c: Context, id: Int, action: String): PendingIntent {
            val intent = Intent(c, MainActivity::class.java).setAction(action)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            return PendingIntent.getActivity(c, id, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }

        internal fun schedule(c: Context) {
            val access = access(c)
            if (access == null || ids(c).none { selectedArea(c, it, access) > 0 }) {
                render(c)
                return
            }
            val job = JobInfo.Builder(JOB, ComponentName(c, SensorWidgetJob::class.java))
                .setOverrideDeadline(0).build()
            c.getSystemService(JobScheduler::class.java).schedule(job)
        }

        internal fun render(c: Context, areas: JSONArray? = null, error: String? = null) {
            revision++
            val widgetIds = ids(c)
            if (widgetIds.isEmpty()) return
            val access = access(c)
            val byArea = areas?.let { rows -> (0 until rows.length()).map(rows::getJSONObject).associateBy { it.getLong("id") } }
            val manager = AppWidgetManager.getInstance(c)
            for (id in widgetIds) {
                val selection = access?.let { selectedArea(c, id, it) } ?: 0L
                val area = byArea?.get(selection)
                val rows = area?.optJSONArray("readings")
                val readings = rows?.let { (0 until it.length()).map(it::getJSONObject).associateBy { r -> r.getString("type") } }.orEmpty()
                val time = readings.values.mapNotNull(::sampleInstant).maxOrNull()?.atZone(ZoneId.systemDefault())?.format(stamp)
                val status = when {
                    access == null -> "Chạm để đăng nhập và chọn khu vực"
                    selection == 0L -> "Chạm để chọn khu vực được cấp"
                    error != null -> error
                    areas == null -> "Đang cập nhật…"
                    area == null -> "Quyền xem đã thay đổi. Chạm để chọn lại."
                    time == null -> "Chưa có thời điểm đo"
                    else -> "Mẫu mới nhất · $time"
                }
                val open = launch(c, id, OPEN)
                val choose = launch(c, id, CHOOSE)
                val refresh = PendingIntent.getBroadcast(c, id, Intent(c, SensorWidget::class.java).setAction(REFRESH),
                    PendingIntent.FLAG_IMMUTABLE)

                fun layout(compact: Boolean) = RemoteViews(c.packageName, R.layout.sensor_widget).apply {
                    setTextViewText(R.id.widget_title, area?.getString("name") ?: "Cảm biến AgriCard")
                    setTextViewTextSize(R.id.widget_title, TypedValue.COMPLEX_UNIT_SP, if (compact) 18f else 22f)
                    setTextViewText(R.id.widget_time, if (compact && time != null) time else status)
                    setContentDescription(R.id.widget_time, status)
                    setTextViewText(R.id.widget_status, status)
                    setViewVisibility(R.id.widget_time, if (area != null) View.VISIBLE else View.GONE)
                    setViewVisibility(R.id.widget_status, if (area == null) View.VISIBLE else View.GONE)
                    setViewVisibility(R.id.widget_metrics, if (area != null) View.VISIBLE else View.GONE)
                    setViewVisibility(R.id.widget_actions, if (!compact && selection != 0L) View.VISIBLE else View.GONE)
                    val showIcons = compact && selection != 0L
                    setViewVisibility(R.id.widget_compact_actions, if (showIcons) View.VISIBLE else View.GONE)
                    setViewVisibility(R.id.widget_mark, if (showIcons) View.GONE else View.VISIBLE)
                    if (area != null) for ((type, viewId) in metrics) {
                        val reading = sensorValue(readings[type])
                        setTextViewText(viewId, formatReading(reading))
                        setTextViewTextSize(viewId, TypedValue.COMPLEX_UNIT_SP, if (compact) 23f else 30f)
                        setContentDescription(viewId, reading ?: "Chưa có số đo")
                    }
                    setOnClickPendingIntent(R.id.widget_open, open)
                    setOnClickPendingIntent(if (compact) R.id.widget_choose_icon else R.id.widget_choose, choose)
                    setOnClickPendingIntent(if (compact) R.id.widget_refresh_icon else R.id.widget_refresh, refresh)
                }

                val view = if (Build.VERSION.SDK_INT >= 31) {
                    RemoteViews(mapOf(compactSize to layout(true), fullSize to layout(false)))
                } else {
                    val options = manager.getAppWidgetOptions(id)
                    layout(options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT) < fullSize.height ||
                        options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH) < fullSize.width)
                }
                manager.updateAppWidget(id, view)
            }
        }

        private fun formatReading(reading: String?): CharSequence {
            if (reading == null) return "—"
            val unit = reading.lastIndexOf(' ')
            if (unit < 0) return reading
            return SpannableString(reading).apply {
                setSpan(RelativeSizeSpan(0.65f), unit, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
    }
}

class SensorWidgetJob : JobService() {
    private var runId = 0
    override fun onStartJob(params: JobParameters): Boolean {
        val access = SensorWidget.access(this) ?: run { SensorWidget.render(this); return false }
        val version = SensorWidget.revision
        val run = ++runId
        Thread {
            val result = runCatching {
                ApiClient(access.server).apply { token = access.grant }.callArray("/employee/widget/areas")
            }
            Handler(Looper.getMainLooper()).post {
                if (run != runId) return@post
                if (version == SensorWidget.revision && access == SensorWidget.access(this)) {
                    val failure = result.exceptionOrNull()
                    if (failure is ApiFailure && failure.status in listOf(401, 403)) SensorWidget.signedOut(this)
                    else SensorWidget.render(this, result.getOrNull(), if (failure != null) "Chưa kết nối được máy chủ" else null)
                }
                jobFinished(params, false)
            }
        }.start()
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean { runId++; return true }
}
