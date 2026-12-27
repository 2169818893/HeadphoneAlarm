package com.headphonealarm.data

import android.content.Context
import android.os.UserManager
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

private val Context.alarmDataStore: DataStore<Preferences> by preferencesDataStore(name = "alarm_store")

/**
 * 闹钟持久化仓库。整表以 JSON 形式存放，读多写少，避免引入数据库层的复杂度。
 */
class AlarmRepository(private val context: Context) {

    // 显式指定设备加密目录，避免 preferencesDataStore 委托切回 applicationContext。
    private val bootStore = PreferenceDataStoreFactory.create {
        val device = context.createDeviceProtectedStorageContext()
        File(device.noBackupFilesDir, "boot_alarms.preferences_pb")
    }
    private val storageLock = Mutex()
    private var syncedAfterUnlock = false

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /** 全量闹钟列表（按时间排序） */
    val alarms: Flow<List<AlarmItem>> = flow {
        val store = storageLock.withLock { currentStore() }
        emitAll(store.data.map { prefs ->
            val rows = decode(prefs[KEY_ALARMS])
            if (store === bootStore) rows.map { it.forDirectBoot() } else rows
        })
    }

    suspend fun getById(id: Long): AlarmItem? =
        alarms.first().firstOrNull { it.id == id }

    suspend fun upsert(item: AlarmItem) = mutate { list ->
        val index = list.indexOfFirst { it.id == item.id }
        if (index >= 0) list.toMutableList().also { it[index] = item } else list + item
    }

    suspend fun remove(id: Long) = mutate { list -> list.filterNot { it.id == id } }

    suspend fun markFired(id: Long) = mutate { list ->
        list.map { if (it.id == id) it.copy(enabled = false, consumedByFire = true) else it }
    }

    suspend fun setSnoozedUntil(id: Long, until: Long?) = mutate { list ->
        list.map { if (it.id == id) it.copy(snoozedUntil = until) else it }
    }

    private suspend fun mutate(block: (List<AlarmItem>) -> List<AlarmItem>) = storageLock.withLock {
        val store = currentStore()
        val saved = store.edit { prefs ->
            val next = block(decode(prefs[KEY_ALARMS])).sortedForDisplay()
            prefs[KEY_ALARMS] = json.encodeToString(next)
            if (store === bootStore) prefs[BOOT_CHANGED] = true
        }
        if (store !== bootStore) updateBootCopy(saved)
    }

    // 每次操作都检查解锁状态。响铃服务可能从开机一直运行到用户解锁后。
    private suspend fun currentStore(): DataStore<Preferences> {
        if (syncedAfterUnlock) return context.alarmDataStore
        if (!context.getSystemService(UserManager::class.java).isUserUnlocked) return bootStore

        val userStore = context.alarmDataStore
        val boot = bootStore.data.first()
        val saved = if (boot[BOOT_CHANGED] == true) {
            val states = decode(boot[KEY_ALARMS]).associateBy { it.id }
            userStore.edit { prefs ->
                val merged = decode(prefs[KEY_ALARMS]).map { alarm ->
                    val state = states[alarm.id] ?: return@map alarm
                    // 首次解锁前只会改变触发和贪睡状态，保留原来的标签及铃声。
                    alarm.copy(enabled = state.enabled, consumedByFire = state.consumedByFire,
                        snoozedUntil = state.snoozedUntil)
                }
                prefs[KEY_ALARMS] = json.encodeToString(merged)
            }
        } else userStore.data.first()
        // 兼容覆盖安装，第一次读取旧版闹钟时建立开机副本。
        updateBootCopy(saved)
        syncedAfterUnlock = true
        return userStore
    }

    private suspend fun updateBootCopy(saved: Preferences) {
        val rows = decode(saved[KEY_ALARMS])
            .filter { it.enabled || it.snoozedUntil != null }
            .map { it.forDirectBoot() }
        bootStore.edit { prefs ->
            prefs[KEY_ALARMS] = json.encodeToString(rows)
            prefs.remove(BOOT_CHANGED)
        }
    }

    private fun decode(raw: String?): List<AlarmItem> {
        if (raw == null) return emptyList()
        // A corrupt/non-list value is NOT an empty alarm store. Failing the read also prevents
        // edit() from replacing the original bytes with a new list on the next mutation.
        return json.decodeFromString<List<AlarmItem>>(raw).sortedForDisplay()
    }

    private fun List<AlarmItem>.sortedForDisplay(): List<AlarmItem> =
        sortedWith(compareBy({ it.hour }, { it.minute }))

    private companion object {
        val BOOT_CHANGED = booleanPreferencesKey("changed_before_unlock")
        val KEY_ALARMS = stringPreferencesKey("alarms_json")
    }
}
