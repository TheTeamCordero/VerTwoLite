package com.parejaplay

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.widget.Toast

/**
 * Pantalla transparente que pide el permiso del sistema para transmitir la pantalla y le entrega el resultado
 * al servicio. Android solo permite pedirlo desde una Activity.
 */
class ScreenShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            val mpm = getSystemService(MediaProjectionManager::class.java)
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ)
        } catch (e: Exception) {
            Toast.makeText(this, "No se pudo pedir el permiso para compartir la pantalla", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ) {
            if (resultCode == RESULT_OK && data != null) {
                startForegroundService(
                    Intent(this, CallService::class.java)
                        .setAction(CallService.ACTION_SHARE)
                        .putExtra(CallService.EXTRA_CODE, resultCode)
                        .putExtra(CallService.EXTRA_DATA, data)
                )
            } else {
                Toast.makeText(this, "No se compartió la pantalla", Toast.LENGTH_SHORT).show()
            }
        }
        finish()
    }

    private companion object {
        const val REQ = 77
    }
}
