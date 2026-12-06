package app.tiviate.data

import android.content.Context

/** Android: the event log lives in the app's own files. */
fun EventLog.Companion.init(context: Context) = init(context.filesDir)
