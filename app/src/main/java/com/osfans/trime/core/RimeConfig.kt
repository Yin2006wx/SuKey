/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.core

import timber.log.Timber
import java.util.concurrent.atomic.AtomicLong

class RimeConfig private constructor(
    initialPeer: Long,
) : AutoCloseable {
    private val peer = AtomicLong(initialPeer)

    private inline fun <T> withHandle(default: T, block: (Long) -> T): T {
        val handle = peer.get()
        return if (handle == 0L) default else block(handle)
    }

    fun getInt(key: String) = withHandle(null) { getRimeConfigInt(it, key) }

    fun getString(key: String) = withHandle(null) { getRimeConfigString(it, key) }

    fun getBool(key: String): Boolean? = withHandle(null) { getRimeConfigBool(it, key) }

    /** Values of the members of the map at [key], for the ones non-null. */
    fun <V : Any> getMap(key: String, getMember: RimeConfig.(String) -> V?): Map<String, V> = withHandle(emptyMap()) { handle ->
        val paths = getRimeConfigMapItemPath(handle, key)
        val values = LinkedHashMap<String, V>(paths.size)
        for (path in paths) {
            val value = getMember(this, path) ?: continue
            values[path.substringAfterLast('/')] = value
        }
        values
    }

    fun <E : Any> getList(key: String, getAction: RimeConfig.(String) -> E?): List<E> = withHandle(emptyList()) { handle ->
        val paths = getRimeConfigListItemPath(handle, key)
        val values = ArrayList<E>(paths.size)
        for (path in paths) {
            val value = getAction(this, path)
            if (value == null) {
                Timber.w("Failed to get value '${getString(path)}' as expected on path '$path'")
                continue
            }
            values.add(value)
        }
        values
    }

    fun setBool(key: String, value: Boolean) = withHandle(Unit) { setRimeConfigBool(it, key, value) }

    override fun close() {
        val handle = peer.getAndSet(0L)
        if (handle != 0L) {
            closeRimeConfig(handle)
        }
    }

    companion object {
        fun openConfig(configId: String): RimeConfig = RimeConfig(openRimeConfig(configId))

        fun openUserConfig(configId: String): RimeConfig = RimeConfig(openRimeUserConfig(configId))

        fun openSchema(schemaId: String): RimeConfig = RimeConfig(openRimeSchema(schemaId))

        @JvmStatic
        private external fun openRimeConfig(configId: String): Long

        @JvmStatic
        private external fun openRimeUserConfig(configId: String): Long

        @JvmStatic
        private external fun openRimeSchema(schemaId: String): Long

        @JvmStatic
        private external fun getRimeConfigInt(peer: Long, key: String): Int?

        @JvmStatic
        private external fun getRimeConfigBool(peer: Long, key: String): Boolean?

        @JvmStatic
        private external fun getRimeConfigString(peer: Long, key: String): String?

        @JvmStatic
        private external fun getRimeConfigListItemPath(peer: Long, key: String): Array<String>

        @JvmStatic
        private external fun getRimeConfigMapItemPath(peer: Long, key: String): Array<String>

        @JvmStatic
        private external fun setRimeConfigBool(peer: Long, key: String, value: Boolean)

        @JvmStatic
        private external fun closeRimeConfig(peer: Long)
    }
}
