package app.tiviate.data

import android.content.Context
import androidx.datastore.preferences.preferencesDataStoreFile

/** Android: the settings file in the app's own storage. */
fun SettingsStore.Companion.create(context: Context): SettingsStore = forFile(context.preferencesDataStoreFile("settings"))
