package vn.agricard.mobile

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/** Widget only opens the app. Never carries credentials or bypasses authentication. */
class FarmWidget: AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        for (id in ids) {
            manager.updateAppWidget(id,createViews(context,id))
        }
    }
    fun createViews(context: Context,id: Int): RemoteViews {
        val view=RemoteViews(context.packageName,R.layout.farm_widget)
        val intent=Intent(context,MainActivity::class.java).setAction("vn.agricard.OPEN_FARM")
        view.setOnClickPendingIntent(R.id.open_farm,PendingIntent.getActivity(context,id,intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        return view
    }
}
