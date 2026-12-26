package com.koratime.cast

import android.app.Presentation
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.view.Display
import android.view.WindowManager
import androidx.media3.common.Player
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

/**
 * القناة بملء شاشة التلفزيون أثناء عكس الشاشة.
 *
 * العكس وحده ينقل شاشة الجوال كما هي: صورة طولية، أو عرضية بنسبة الجوال
 * (٢٠:٩) داخل التلفزيون (١٦:٩)، فتظهر القناة صغيرة بإطار أسود من كل جهة.
 * حين يعلن النظام شاشة العرض (Smart View وMiracast وغيرها) نعرض عليها
 * القناة وحدها بدقّتها، والجوال يبقى حرّاً لبقية التطبيق.
 */
class TvPresentation(
    context: Context,
    display: Display,
    private val player: Player
) : Presentation(context, display) {

    private var view: PlayerView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val playerView = PlayerView(context).apply {
            useController = false
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            setShutterBackgroundColor(Color.BLACK)
            setBackgroundColor(Color.BLACK)
            setKeepContentOnPlayerReset(true)
            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
            this.player = this@TvPresentation.player
        }
        view = playerView
        setContentView(playerView)
    }

    override fun onStop() {
        view?.player = null
        view = null
        super.onStop()
    }
}
