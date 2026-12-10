package org.libreframe.app.studio

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.util.Log

internal object RateApp {
    fun open(packageName: String, launch: (Intent) -> Unit): Boolean {
        val store = Intent(
            Intent.ACTION_VIEW,
            Uri.Builder().scheme("market").authority("details").appendQueryParameter("id", packageName).build(),
        ).setPackage("com.android.vending")
        val browser = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://play.google.com/store/apps/details").buildUpon().appendQueryParameter("id", packageName).build(),
        )
        for (intent in listOf(store, browser)) {
            try {
                launch(intent)
                return true
            } catch (error: ActivityNotFoundException) {
                Log.w("StudioRating", "No handler for rating link: ${intent.data?.scheme}", error)
            } catch (error: SecurityException) {
                Log.w("StudioRating", "Rating link was refused: ${intent.data?.scheme}", error)
            }
        }
        return false
    }
}
