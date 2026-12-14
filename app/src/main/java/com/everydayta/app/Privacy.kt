package com.everydayta.app

import android.content.Context
import android.view.WindowManager
import androidx.fragment.app.FragmentActivity

/** User-controlled protection for screenshots, screen recording and app previews. */
object ScreenshotPreferences {
    private const val PREFS = "privacy"
    private const val ALLOW_SCREENSHOTS = "allow_screenshots"

    fun allows(context: Context): Boolean = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getBoolean(ALLOW_SCREENSHOTS, BuildConfig.DEBUG)

    fun setAllows(context: Context, allows: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(ALLOW_SCREENSHOTS, allows)
            .apply()
    }
}

fun FragmentActivity.applyScreenshotProtection() {
    if (ScreenshotPreferences.allows(this)) {
        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    } else {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
}
