package io.fyno.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class NetworkStateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        context?.let { RequestHandler.kickDrain(it) }
    }
}
