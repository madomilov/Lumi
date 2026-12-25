package app.lumi.test

import android.app.Activity
import android.os.Bundle
import android.view.WindowManager

/** A black screen at the lowest brightness. The phone stays awake while it's open, with no setting changed. */
class AwakeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply { screenBrightness = .01f }
    }
}
