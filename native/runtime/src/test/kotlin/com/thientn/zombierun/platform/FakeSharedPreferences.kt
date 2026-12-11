package com.thientn.zombierun.platform

import android.content.SharedPreferences

/**
 * SharedPreferences trong bộ nhớ cho test thuần JVM. Ghi lại mọi lần commit/apply vào [journal] dùng chung (để kiểm
 * tra thứ tự ghi giữa các file) và có thể làm commit thất bại ([failCommit]: không ghi gì, trả false).
 */
internal class FakeSharedPreferences(
    private val name: String,
    private val journal: MutableList<String> = ArrayList(),
) : SharedPreferences {
    val data = LinkedHashMap<String, Any?>()
    var failCommit = false

    override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)

    override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        data[key] as? MutableSet<String> ?: defValues

    override fun getInt(key: String?, defValue: Int): Int = data[key] as? Int ?: defValue

    override fun getLong(key: String?, defValue: Long): Long = data[key] as? Long ?: defValue

    override fun getFloat(key: String?, defValue: Float): Float = data[key] as? Float ?: defValue

    override fun getBoolean(key: String?, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue

    override fun contains(key: String?): Boolean = data.containsKey(key)

    override fun edit(): SharedPreferences.Editor = Ed()

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    private inner class Ed : SharedPreferences.Editor {
        private val puts = LinkedHashMap<String, Any?>()
        private val removes = LinkedHashSet<String>()
        private var clear = false

        override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply { puts[key!!] = value }

        override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = apply { puts[key!!] = values }

        override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply { puts[key!!] = value }

        override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply { puts[key!!] = value }

        override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply { puts[key!!] = value }

        override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply { puts[key!!] = value }

        override fun remove(key: String?): SharedPreferences.Editor = apply { removes.add(key!!) }

        override fun clear(): SharedPreferences.Editor = apply { clear = true }

        private fun write() {
            if (clear) data.clear()
            for (k in removes) data.remove(k)
            for ((k, v) in puts) if (v == null) data.remove(k) else data[k] = v
        }

        private fun describe(op: String) = "$op $name ${(puts.keys.map { "+$it" } + removes.map { "-$it" }).joinToString(",")}"

        override fun commit(): Boolean {
            if (failCommit) {
                journal.add(describe("commit-failed"))
                return false
            }
            write()
            journal.add(describe("commit"))
            return true
        }

        override fun apply() {
            write()
            journal.add(describe("apply"))
        }
    }
}
