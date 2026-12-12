package dev.phoneserver

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle

/**
 * The one screen Android insists on: the system's screen-capture consent. Launched from the
 * MirrorCast notification (a background app cannot show it), then hands the token to
 * [MirrorService] and disappears.
 */
class MirrorConsentActivity : Activity() {
    private var asked = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            finish()
            return
        }
        ask()
    }

    private fun ask() {
        if (asked) return
        asked = true
        val manager = getSystemService(MediaProjectionManager::class.java)
        runCatching { startActivityForResult(manager.createScreenCaptureIntent(), REQUEST) }
            .onFailure {
                MirrorService.rememberError(this, "This phone cannot show the screen-capture prompt: ${it.message}")
                finish()
            }
    }

    @Deprecated("The system consent screen only returns through onActivityResult")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST) return
        if (resultCode == RESULT_OK && data != null) {
            MirrorService.rememberError(this, null)
            MirrorService.launch(this, resultCode, data)
        } else {
            MirrorService.rememberError(this, "Screen capture was not allowed on the phone. Press Start in MirrorCast to ask again.")
        }
        finish()
    }

    private companion object {
        const val REQUEST = 41
    }
}
