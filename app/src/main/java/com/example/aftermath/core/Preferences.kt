package com.example.aftermath.core

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import androidx.datastore.preferences.core.stringPreferencesKey
import javax.inject.Inject
import javax.inject.Singleton

private val Context.preferences by preferencesDataStore("aftermath_preferences")
@Singleton
class Preferences(private val store: androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences>) {
    @Inject constructor(@ApplicationContext context: Context) : this(context.preferences)

    val values = store.data
    suspend fun set(key: String, value: Boolean?) {
        store.edit {
            val preference = booleanPreferencesKey(key)
            if (value == null) it.remove(preference) else it[preference] = value
        }
    }
    suspend fun setText(key: String, value: String) { store.edit { it[stringPreferencesKey(key)] = value } }
    suspend fun claim(key: String, value: String): Boolean {
        var claimed = false
        store.edit {
            val preference = stringPreferencesKey(key)
            if (it[preference] != value) {
                it[preference] = value
                claimed = true
            }
        }
        return claimed
    }
    suspend fun restore(values: Map<String, Any>) {
        store.edit { preferences ->
            preferences.clear()
            values.forEach { (key, value) ->
                when (value) {
                    is Boolean -> preferences[booleanPreferencesKey(key)] = value
                    is String -> preferences[stringPreferencesKey(key)] = value
                }
            }
        }
    }
}
