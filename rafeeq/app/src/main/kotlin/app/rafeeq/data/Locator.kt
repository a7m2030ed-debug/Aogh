package app.rafeeq.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import app.rafeeq.core.GeoPoint

object Locator {
    private val permissions = arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)

    fun permitted(context: Context) = permissions.any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

    /** الموقع مرة واحدة، أو null إذا تعذّر. */
    @SuppressLint("MissingPermission")
    fun once(context: Context, onResult: (GeoPoint?) -> Unit) {
        val m = context.getSystemService(LocationManager::class.java)
        val provider = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
            .firstOrNull { it in m.allProviders && m.isProviderEnabled(it) }
        if (!permitted(context) || provider == null) return onResult(null)
        try {
            LocationManagerCompat.getCurrentLocation(m, provider, null as CancellationSignal?, ContextCompat.getMainExecutor(context)) { l ->
                val best = l ?: m.allProviders.firstNotNullOfOrNull { p -> m.getLastKnownLocation(p) }
                onResult(best?.let { GeoPoint(it.latitude, it.longitude) })
            }
        } catch (_: SecurityException) {
            onResult(null) // مزوّد GPS يلزمه الإذن الدقيق، وقد يُعطى التقريبي وحده.
        }
    }
}
