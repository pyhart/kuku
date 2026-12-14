package com.ryanjr.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONObject

/** Accounts used or picked lately, newest first, so the few you really use stay at the top of every long list. */
object AcctRecent {
    private fun list(): List<String> = Api.prefs.getString("acct_recent", "").orEmpty().split("\n").filter { it.isNotBlank() }
    fun touch(email: String) {
        val e = email.trim().lowercase(); if (e.isBlank()) return
        Api.prefs.edit().putString("acct_recent", (listOf(e) + list().filter { it != e }).take(80).joinToString("\n")).apply()
    }
    fun rank(email: String): Int { val i = list().indexOf(email.trim().lowercase()); return if (i < 0) Int.MAX_VALUE else i }
}

/** mode: "recent" (lately used first, then newest), "name", or "new" (latest added first). */
fun sortAccts(all: List<JSONObject>, mode: String): List<JSONObject> = when (mode) {
    "name" -> all.sortedBy { it.optString("nickname").ifBlank { it.optString("email") }.lowercase() }
    "new" -> all.reversed()
    else -> all.withIndex().sortedWith(compareBy({ AcctRecent.rank(it.value.optString("email")) }, { -it.index })).map { it.value }
}

fun matchesAcct(a: JSONObject, q: String): Boolean {
    val t = q.trim(); if (t.isBlank()) return true
    return a.optString("email").contains(t, true) || a.optString("nickname").contains(t, true) || a.optString("uid").contains(t, true)
}

@Composable
fun rememberSortMode(): MutableState<String> {
    val st = remember { mutableStateOf(Api.prefs.getString("acct_sort", "recent").orEmpty().ifBlank { "recent" }) }
    return st
}

/** One search box plus three sort chips and a count, the same on every account list. */
@Composable
fun AcctFilter(q: String, onQ: (String) -> Unit, mode: MutableState<String>, shown: Int, total: Int) {
    Column {
        OutlinedTextField(q, onQ, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(28.dp), leadingIcon = { Icon(Icons.Rounded.Search, null) }, placeholder = { Text("Search name, email or id") })
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            listOf("recent" to "Recent", "name" to "A–Z", "new" to "Newest").forEach { (k, label) ->
                FilterChip(mode.value == k, { mode.value = k; Api.prefs.edit().putString("acct_sort", k).apply() }, { Text(label) })
            }
            Spacer(Modifier.weight(1f))
            Text(if (shown == total) "$total" else "$shown of $total", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
