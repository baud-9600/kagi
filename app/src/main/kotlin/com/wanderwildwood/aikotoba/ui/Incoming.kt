package com.wanderwildwood.aikotoba.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.wanderwildwood.aikotoba.importer.Import
import com.wanderwildwood.aikotoba.importer.Recognised

/** What another app handed over: codes (a link, a QR picture, an export). */
object Incoming {

    sealed class What {
        data class Codes(val recognised: Recognised) : What()
        object Nothing : What()
    }

    /** Blocking only for a picture, which is read for its QR code; called from a coroutine. */
    suspend fun read(context: Context, intent: Intent): What = when (intent.action) {
        Intent.ACTION_VIEW -> {
            val uri = intent.data
            if (uri != null && (uri.scheme.equals("otpauth", true) || uri.scheme.equals("otpauth-migration", true))) {
                What.Codes(Import.recognise(uri.toString()))
            } else {
                What.Nothing
            }
        }
        Intent.ACTION_SEND -> {
            val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
            @Suppress("DEPRECATION")
            val stream = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            when {
                text != null -> What.Codes(Import.recognise(text))
                stream != null && intent.type.orEmpty().startsWith("image/") -> What.Codes(readPicture(context, stream))
                stream != null -> What.Codes(
                    runCatching {
                        Import.recognise(context.contentResolver.openInputStream(stream)!!.use { it.readBytes().toString(Charsets.UTF_8) })
                    }.getOrDefault(Recognised.Nothing),
                )
                else -> What.Nothing
            }
        }
        else -> What.Nothing
    }
}
