package com.idxtascope.data

/** True if [tag] (e.g. "v1.2.0") is a higher version than [current] (e.g. "1.1.0" or "0.0.7-dev"). */
fun isNewerVersion(tag: String, current: String): Boolean {
    fun parts(v: String) = v.trimStart('v', 'V').substringBefore('-').split(".").map { it.toIntOrNull() ?: 0 }
    val a = parts(tag)
    val b = parts(current)
    for (i in 0 until maxOf(a.size, b.size)) {
        val x = a.getOrElse(i) { 0 }
        val y = b.getOrElse(i) { 0 }
        if (x != y) return x > y
    }
    return false
}
