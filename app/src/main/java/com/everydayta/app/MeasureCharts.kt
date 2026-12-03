package com.everydayta.app

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.max
import kotlin.math.min

/** Shared chart renderer for Compose previews and compact home-screen widgets.
 * One real chronological X axis, optional independent Y axes, signed values,
 * multiple series, grouped boxplots and category/count bars.
 */
object MeasureCharts {
    val ink=0xff223a35.toInt()
    val muted=0xff73817d.toInt()
    val lines=intArrayOf(0xff167a71.toInt(),0xffd27c4b.toInt(),0xff527ab5.toInt(),
        0xff9476ab.toInt(),0xffa46e80.toInt(),0xff6a9846.toInt(),0xffb3a242.toInt(),0xff665aab.toInt())
    private val axisFmt=DateTimeFormatter.ofPattern("dd MMM")

    data class Point(val epoch:Long,val value:Double)
    data class Series(val name:String,val unit:String,val right:Boolean,val points:List<Point>,val color:Int)

    fun series(tracker:MeasureTracker, events:List<MeasureEvent>):List<Series> = tracker.variables.mapIndexed { i, variable ->
        val points=if(tracker.mode==MeasureMode.NUMERIC) events.mapNotNull { event ->
            event.values[variable.id]?.let { Point(Instant.parse(event.observedAt).toEpochMilli(),it) }
        } else MeasurementRules.projectCounter(tracker.mode,events,variable.id).map { (time,value)->
            Point(Instant.parse(time).toEpochMilli(),value)
        }
        Series(variable.label,variable.unit,variable.rightAxis,points.sortedBy {it.epoch},lines[i%lines.size])
    }

    private fun text(canvas:Canvas, p:Paint, value:String,x:Float,y:Float, color:Int, size:Float,
                     align:Paint.Align=Paint.Align.LEFT) {
        p.color=color;p.style=Paint.Style.FILL;p.textSize=size;p.textAlign=align
        canvas.drawText(value.take(35),x,y,p)
    }
    private fun fmt(v:Double,axisSpan:Double):String {
        if (!v.isFinite()) return "—"
        val precision = when {
            axisSpan < .001 -> 6
            axisSpan < .01 -> 5
            axisSpan < .1 -> 4
            axisSpan < 1 -> 3
            axisSpan < 10 -> 2
            axisSpan < 100 -> 1
            else -> 0
        }
        return String.format(java.util.Locale.US,"%.${precision}f",v)
    }
    private fun quartile(sorted:List<Double>,q:Double):Double {
        val index=(sorted.size-1)*q
        val start=index.toInt()
        val fraction=index-start
        return sorted[start]*(1-fraction)+sorted[min(start+1,sorted.lastIndex)]*fraction
    }

    fun draw(canvas:Canvas, width:Float, height:Float, tracker:MeasureTracker, events:List<MeasureEvent>, kind:String,
             days:Int=30,endAtMillis:Long=System.currentTimeMillis()) {
        val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply {strokeCap=Paint.Cap.ROUND;strokeJoin=Paint.Join.ROUND}
        canvas.drawColor(0xfffafcfb.toInt())
        val all=series(tracker,events)
        val now=endAtMillis
        val from=if(days<=0)Long.MIN_VALUE else now-days*86400_000L
        val s=all.map { it.copy(points=it.points.filter {p->p.epoch>=from && p.epoch<=now}) }.filter {it.points.isNotEmpty()}
        val left=59f;val right=width-61f;val top=31f;val bottom=height-52f
        if (right<=left+15 || bottom<=top+15)return
        // Even empty periods retain the configured Y-axis limits.
        val chartType=if(MeasureChartPreferences.validFormat(kind))kind else tracker.chartStyle
        val values=all.mapIndexed {index, series -> tracker.variables[index].id to
            series.points.filter {it.epoch>=from && it.epoch<=now}.map(Point::value) }.toMap()
        val axes=mapOf(false to MeasureChartPreferences.range(tracker.variables,values,false,chartType=="Bars"),
            true to MeasureChartPreferences.range(tracker.variables,values,true,chartType=="Bars"))
        val xMin=s.flatMap {it.points}.minOfOrNull {it.epoch } ?: from.coerceAtLeast(0)
        val xMax=s.flatMap {it.points}.maxOfOrNull {it.epoch } ?: now
        fun x(epoch:Long):Float=if(xMin==xMax) (left+right)/2 else left+((epoch-xMin).toDouble()/(xMax-xMin)*(right-left)).toFloat()
        fun y(value:Double,r:Boolean):Float {val bounds=axes.getValue(r);return bottom-((value-bounds.low)/(bounds.high-bounds.low)*(bottom-top)).toFloat()}
        for (tick in 0..4) {
            val y=top+(bottom-top)*tick/4
            paint.color=0xffdce7e2.toInt();paint.strokeWidth=1f
            canvas.drawLine(left,y,right,y,paint)
            if(tracker.variables.any {!it.rightAxis}) {
                val bounds=axes.getValue(false)
                text(canvas,paint,fmt(bounds.high-(bounds.high-bounds.low)*tick/4,bounds.high-bounds.low),left-5,y+4,muted,10f,Paint.Align.RIGHT)
            }
            if(tracker.variables.any {it.rightAxis}) {
                val bounds=axes.getValue(true)
                text(canvas,paint,fmt(bounds.high-(bounds.high-bounds.low)*tick/4,bounds.high-bounds.low),right+5,y+4,muted,10f)
            }
        }
        if(s.isEmpty()) {
            text(canvas,paint,"No readings in this period",width/2,height/2,muted,15f,Paint.Align.CENTER)
        } else {
        // Clip any historical out-of-range points, never distort configured axes.
        canvas.save()
        canvas.clipRect(left,top,right,bottom)
        if(chartType=="Line" || chartType=="Points") {
            s.forEach {series->
                val p=series.points
                paint.color=series.color;paint.strokeWidth=2.7f;paint.style=Paint.Style.STROKE
                if(chartType=="Line") for(i in 1 until p.size)
                    canvas.drawLine(x(p[i-1].epoch),y(p[i-1].value,series.right),x(p[i].epoch),y(p[i].value,series.right),paint)
                paint.style=Paint.Style.FILL
                // An out-of-range reading remains visible as a point at the boundary;
                // its original value is unchanged in the stored event and CSV.
                p.forEach {canvas.drawCircle(x(it.epoch),y(it.value,series.right).coerceIn(top,bottom),3.2f,paint)}
            }
         } else if(chartType=="Bars") {
            val groupCount=s.size
            val step=(right-left)/groupCount
            s.forEachIndexed {index,series->
                val value=series.points.last().value
                val baseline=y(0.0,series.right).coerceIn(top,bottom)
                val valY=y(value,series.right).coerceIn(top,bottom)
                paint.color=series.color;paint.style=Paint.Style.FILL
                val x=left+step*index+step*.19f
                canvas.drawRoundRect(RectF(x,min(valY,baseline),x+step*.62f,max(valY,baseline)),3f,3f,paint)
                // Series labels are painted outside the clipped plotting rectangle.
            }
        } else { // Box-and-whisker, one distribution per series
            val step=(right-left)/s.size
            s.forEachIndexed {index,series->
                val samples=series.points.map {it.value}.sorted()
                val q1=quartile(samples,.25);val median=quartile(samples,.5);val q3=quartile(samples,.75)
                val iqr=q3-q1
                val lo=samples.firstOrNull {it>=q1-1.5*iqr} ?: samples.first()
                val hi=samples.lastOrNull {it<=q3+1.5*iqr} ?: samples.last()
                val x=left+step*(index+.5f)
                val boxWidth=min(29f,step*.28f)
                paint.color=series.color;paint.strokeWidth=2f;paint.style=Paint.Style.STROKE
                canvas.drawLine(x,y(lo,series.right),x,y(hi,series.right),paint)
                canvas.drawLine(x-boxWidth/2,y(lo,series.right),x+boxWidth/2,y(lo,series.right),paint)
                canvas.drawLine(x-boxWidth/2,y(hi,series.right),x+boxWidth/2,y(hi,series.right),paint)
                paint.style=Paint.Style.FILL
                val rect=RectF(x-boxWidth,min(y(q3,series.right),y(q1,series.right)),x+boxWidth,
                    max(y(q3,series.right),y(q1,series.right)))
                canvas.drawRoundRect(rect,3f,3f,paint)
                paint.color=0xffffffff.toInt();paint.strokeWidth=2f
                canvas.drawLine(x-boxWidth,y(median,series.right),x+boxWidth,y(median,series.right),paint)
                paint.color=series.color
                samples.filter {it<lo||it>hi}.forEach {canvas.drawCircle(x,y(it,series.right),2.6f,paint)}
                // Series labels are painted outside the clipped plotting rectangle.
            }
        }
        canvas.restore()
        if(chartType=="Line" || chartType=="Points") {
            val zone=ZoneId.systemDefault()
            text(canvas,paint,Instant.ofEpochMilli(xMin).atZone(zone).format(axisFmt),left,bottom+20,muted,11f)
            text(canvas,paint,Instant.ofEpochMilli(xMax).atZone(zone).format(axisFmt),right,bottom+20,muted,11f,Paint.Align.RIGHT)
        } else {
            val step=(right-left)/s.size
            s.forEachIndexed { index, serie ->
                text(canvas,paint,serie.name.take(9),left+step*(index+.5f),bottom+20,muted,10f,Paint.Align.CENTER)
            }
        }
        }
        // Compact legend: units and axis allocation are explicit to avoid misleading dual scaling.
        val spacing=(width-15f)/max(1,all.size)
        all.forEachIndexed { index, series->
            paint.color=series.color;paint.strokeWidth=3f
            val x=8f+index*spacing
            canvas.drawLine(x,13f,x+12,13f,paint)
            text(canvas,paint,"${series.name.take(11)} ${series.unit}"+(if(series.right)" (R)" else ""),
                x+15,17f,ink,10f)
        }
    }
}
