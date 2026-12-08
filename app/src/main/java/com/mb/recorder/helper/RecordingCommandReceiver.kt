package com.mb.recorder.helper

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class RecordingCommandReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            "com.mb.recorder.action.START" -> {
                val number = intent.getStringExtra("extra_number").orEmpty()
                HelperRecordingService.start(context, number)
            }

            "com.mb.recorder.action.STOP" -> {
                HelperRecordingService.stop(context)
            }
        }
    }
}
