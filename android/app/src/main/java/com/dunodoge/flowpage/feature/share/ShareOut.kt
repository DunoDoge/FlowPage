package com.dunodoge.flowpage.feature.share

import android.content.Context
import android.content.Intent

/**
 * Launch for the Android system sharesheet (design D05 / task 5.4). The chooser receives only the
 * [SharePayload] built from the user's selection, so no credential, snapshot or diagnostic content is
 * ever attached.
 */
object ShareOut {

    fun buildSendIntent(payload: SharePayload): Intent {
        val intent = Intent(Intent.ACTION_SEND)
        intent.type = "text/plain"
        if (payload.subject.isNotBlank()) {
            intent.putExtra(Intent.EXTRA_SUBJECT, payload.subject)
        }
        intent.putExtra(Intent.EXTRA_TEXT, payload.text)
        return intent
    }

    fun launch(context: Context, payload: SharePayload) {
        val chooser = Intent.createChooser(buildSendIntent(payload), null)
        context.startActivity(chooser)
    }
}