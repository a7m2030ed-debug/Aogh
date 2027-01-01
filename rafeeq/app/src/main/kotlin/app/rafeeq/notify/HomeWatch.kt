package app.rafeeq.notify

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import app.rafeeq.core.GeoPoint
import app.rafeeq.data.Store
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices

/** ينبّه بدعاء الخروج والدخول حين تغادر نطاق البيت أو ترجع إليه. الموقع لا يغادر الجهاز. */
object HomeWatch {
    private const val RADIUS_METERS = 150f
    private const val ID = "home"

    fun permitted(context: Context): Boolean {
        fun has(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
        return has(Manifest.permission.ACCESS_FINE_LOCATION) &&
            (Build.VERSION.SDK_INT < 29 || has(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
    }

    @SuppressLint("MissingPermission")
    fun start(context: Context, home: GeoPoint, onResult: (Boolean) -> Unit = {}) {
        if (!permitted(context)) return onResult(false)
        val fence = Geofence.Builder()
            .setRequestId(ID)
            .setCircularRegion(home.lat, home.lng, RADIUS_METERS)
            .setExpirationDuration(Geofence.NEVER_EXPIRE)
            .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_EXIT or Geofence.GEOFENCE_TRANSITION_ENTER)
            .build()
        val request = GeofencingRequest.Builder().setInitialTrigger(0).addGeofence(fence).build()
        LocationServices.getGeofencingClient(context).addGeofences(request, pending(context))
            .addOnSuccessListener { Store.get(context).setHome(home); onResult(true) }
            .addOnFailureListener { onResult(false) }
    }

    fun stop(context: Context) {
        Store.get(context).setHome(null)
        LocationServices.getGeofencingClient(context).removeGeofences(pending(context))
    }

    fun restore(context: Context) {
        Store.get(context).home.value?.let { start(context, it) }
    }

    // خدمة الموقع تضيف نتيجتها إلى الـIntent، فلا بد أن يكون قابلًا للتعديل.
    private fun pending(context: Context) = PendingIntent.getBroadcast(
        context, 0, Intent(context, HomeReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0,
    )
}
