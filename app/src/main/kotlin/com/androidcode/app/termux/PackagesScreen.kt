package com.androidcode.app.termux

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.androidcode.app.Brain
import com.androidcode.app.ui.Page
import kotlinx.coroutines.launch

private val PACKAGE_NAME = Regex("^[A-Za-z0-9][A-Za-z0-9+._-]*$")

private fun parseInstalled(text: String): List<Pair<String, String>> =
    text.lineSequence().mapNotNull { line ->
        val idx = line.indexOf('\t')
        if (idx <= 0) {
            val name = line.trim()
            if (name.isEmpty()) null else name to ""
        } else {
            line.substring(0, idx).trim() to line.substring(idx + 1).trim()
        }
    }.sortedBy { it.first.lowercase() }.toList()

@Composable
fun PackagesScreen(brain: Brain, back: () -> Unit) {
    val runtime = brain.embedded
    val scope = rememberCoroutineScope()
    val installed = runtime.installed

    var packages by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var log by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var installName by remember { mutableStateOf("") }
    var removeTarget by remember { mutableStateOf<String?>(null) }

    fun loadInstalled() {
        if (!runtime.installed) return
        scope.launch {
            loading = true
            val r = runtime.run("dpkg-query -W", timeoutMs = 60_000)
            if (r.exitCode == 0) {
                packages = parseInstalled(r.stdout)
                error = null
            } else {
                error = r.text().take(900)
            }
            loading = false
        }
    }

    fun runPackageCommand(command: String) {
        if (busy || !runtime.installed) return
        busy = true
        error = null
        log = "$ $command\n"
        scope.launch {
            val r = runtime.run(command, timeoutMs = 900_000)
            log = "$ $command\n" + r.text()
            busy = false
            val pr = runtime.run("dpkg-query -W", timeoutMs = 60_000)
            if (pr.exitCode == 0) {
                packages = parseInstalled(pr.stdout)
                error = null
            } else {
                error = pr.text().take(900)
            }
        }
    }

    LaunchedEffect(installed) {
        if (installed) loadInstalled()
    }

    Page("Packages", back) { mod ->
        Column(mod.imePadding().navigationBarsPadding()) {
            if (!installed) {
                Column(
                    Modifier.fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("Termux is not installed yet", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    if (runtime.installing) {
                        CircularProgressIndicator(Modifier.size(40.dp), strokeWidth = 3.dp)
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "${(runtime.progress * 100).toInt()}% · ${runtime.status}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        runtime.error?.let {
                            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            Spacer(Modifier.height(8.dp))
                        }
                        TextButton({ scope.launch { runtime.ensureInstalled() } }) {
                            Text("Install Termux runtime")
                        }
                    }
                }
            } else {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            {
                                runPackageCommand("DEBIAN_FRONTEND=noninteractive pkg update")
                            },
                            enabled = !busy,
                            modifier = Modifier.weight(1f),
                        ) { Text("Update lists") }
                        OutlinedButton(
                            {
                                runPackageCommand("DEBIAN_FRONTEND=noninteractive pkg upgrade -y -o Dpkg::Options::=--force-confnew")
                            },
                            enabled = !busy,
                            modifier = Modifier.weight(1f),
                        ) { Text("Upgrade") }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            installName,
                            { installName = it.trim() },
                            singleLine = true,
                            label = { Text("Package name") },
                            placeholder = { Text("python, nodejs-lts, git…") },
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(
                            {
                                val name = installName.trim()
                                if (PACKAGE_NAME.matches(name)) {
                                    runPackageCommand("DEBIAN_FRONTEND=noninteractive pkg install -y $name")
                                }
                            },
                            enabled = !busy && PACKAGE_NAME.matches(installName.trim()),
                        ) { Text("Install") }
                    }
                    OutlinedTextField(
                        query,
                        { query = it },
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Outlined.Search, null) },
                        label = { Text("Search installed packages") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                val filtered = remember(packages, query) {
                    val q = query.trim().lowercase()
                    if (q.isEmpty()) packages else packages.filter { it.first.lowercase().contains(q) }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (busy || loading) {
                        CircularProgressIndicator(Modifier.size(15.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.size(8.dp))
                    }
                    val text = when {
                        busy -> "Running package manager…"
                        loading -> "Reading installed packages…"
                        else -> "${filtered.size} of ${packages.size} installed packages"
                    }
                    Text(
                        text,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    if (!busy) TextButton({ loadInstalled() }) { Text("Refresh") }
                }
                error?.let {
                    Text(
                        it,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                    )
                }
                if (log.isNotBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    ) {
                        SelectionContainer {
                            Text(
                                log.takeLast(6000),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                lineHeight = 14.sp,
                                modifier = Modifier.fillMaxWidth().heightIn(max = 130.dp)
                                    .verticalScroll(rememberScrollState()).padding(10.dp),
                            )
                        }
                    }
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    items(filtered, key = { it.first }) { (name, version) ->
                        Row(
                            Modifier.fillMaxWidth().clickable { installName = name }
                                .padding(start = 20.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    name,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (version.isNotEmpty()) {
                                    Text(
                                        version,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            TextButton({ removeTarget = name }) { Text("Remove") }
                        }
                    }
                    if (filtered.isEmpty() && !loading) {
                        item {
                            Text(
                                if (packages.isEmpty()) "No packages reported by dpkg." else "No installed package matches “${query.trim()}”.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(24.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    removeTarget?.let { pkg ->
        AlertDialog(
            onDismissRequest = { removeTarget = null },
            title = { Text("Remove $pkg?") },
            text = { Text("This uninstalls the package and anything that depends on it. Package files you created stay in your home folder.") },
            confirmButton = {
                TextButton({
                    removeTarget = null
                    runPackageCommand("DEBIAN_FRONTEND=noninteractive pkg uninstall -y $pkg")
                }) { Text("Remove") }
            },
            dismissButton = {
                TextButton({ removeTarget = null }) { Text("Cancel") }
            },
        )
    }
}
