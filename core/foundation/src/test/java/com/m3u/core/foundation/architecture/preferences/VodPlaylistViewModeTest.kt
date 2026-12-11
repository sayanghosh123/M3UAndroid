package com.m3u.core.foundation.architecture.preferences

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class VodPlaylistViewModeTest {

    @Test
    fun `storage values round trip cleanly and unknown values fall back to posters`() {
        assertEquals(
            VodPlaylistViewMode.POSTERS,
            VodPlaylistViewMode.fromStorageValue(VodPlaylistViewMode.POSTERS.storageValue),
        )
        assertEquals(
            VodPlaylistViewMode.LIST,
            VodPlaylistViewMode.fromStorageValue(VodPlaylistViewMode.LIST.storageValue),
        )
        assertEquals(
            VodPlaylistViewMode.POSTERS,
            VodPlaylistViewMode.fromStorageValue(null),
        )
        assertEquals(
            VodPlaylistViewMode.POSTERS,
            VodPlaylistViewMode.fromStorageValue("unknown-mode"),
        )
    }

    @Test
    fun `vod playlist view mode persists in settings datastore`() = runBlocking {
        val directory = Files.createTempDirectory("m3u-vod-view-mode").toFile()
        val storeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val store = PreferenceDataStoreFactory.create(
            scope = storeScope,
            produceFile = { File(directory, "settings.preferences_pb") },
        )
        try {
            store.edit { preferences ->
                preferences[PreferencesKeys.VOD_PLAYLIST_VIEW_MODE] =
                    VodPlaylistViewMode.LIST.storageValue
            }
            val persisted = store.flowOf(PreferencesKeys.VOD_PLAYLIST_VIEW_MODE).first()
            assertEquals(VodPlaylistViewMode.LIST, VodPlaylistViewMode.fromStorageValue(persisted))
        } finally {
            storeScope.cancel()
            directory.deleteRecursively()
        }
    }
}
