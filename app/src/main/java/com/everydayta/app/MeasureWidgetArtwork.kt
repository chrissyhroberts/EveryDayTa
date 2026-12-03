package com.everydayta.app

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.min

object MeasureWidgetArtwork {
    fun render(context:Context,definition:MeasureTracker,events:List<MeasureEvent>,options:Bundle,
               chart:String,days:Int,anchor:LocalDate):Bitmap {
        val portrait=context.resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE
        val (hostW,hostH)=WidgetLayoutRules.hostDimensions(
            options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH,250),
            options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT,150),
            options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH,0),
            options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT,0),portrait)
        val factor=min(1.8f,context.resources.displayMetrics.density)
        val w=((hostW-28).coerceAtLeast(90)*factor).toInt().coerceIn(130,1000)
        val h=((hostH-48).coerceAtLeast(38)*factor).toInt().coerceIn(72,1250)
        val bitmap=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
        val canvas=Canvas(bitmap)
        MeasureCharts.draw(canvas,w.toFloat(),h.toFloat(),definition,events,chart,days,
            anchor.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()-1)
        return bitmap
    }
}
