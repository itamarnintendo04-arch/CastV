package com.castv.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.ScreenShare
import androidx.compose.material.icons.filled.SettingsRemote
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.castv.app.AppGraph
import com.castv.app.model.ReceiverInfo

private data class Tab(val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab("מכשירים", Icons.Filled.Devices),
    Tab("שיקוף", Icons.Filled.ScreenShare),
    Tab("מדיה", Icons.Filled.PhotoLibrary),
    Tab("שלט", Icons.Filled.SettingsRemote),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(graph: AppGraph, onStartMirror: () -> Unit, onShutdown: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val target by graph.controller.target.collectAsStateWithLifecycle()
    val receivers by graph.server.receivers.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        graph.controller.messages.collect { snackbar.showSnackbar(it) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("CastV", fontWeight = FontWeight.Bold)
                        Text(
                            target?.let { "יעד: ${it.name}" } ?: "לא נבחר מכשיר יעד",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                },
                actions = {
                    CastRouteButton(Modifier.size(48.dp))
                    IconButton(onClick = onShutdown) {
                        Icon(Icons.Filled.PowerSettingsNew, contentDescription = "כיבוי השרת")
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                tabs.forEachIndexed { i, t ->
                    NavigationBarItem(
                        selected = tab == i,
                        onClick = { tab = i },
                        icon = { Icon(t.icon, contentDescription = null) },
                        label = { Text(t.label) },
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (tab) {
                0 -> DevicesScreen(graph)
                1 -> MirrorScreen(graph, onStartMirror)
                2 -> MediaScreen(graph, onOpenRemote = { tab = 3 })
                else -> RemoteScreen(graph)
            }
        }
    }

    receivers.firstOrNull { !it.approved }?.let { pending ->
        ApprovalDialog(
            receiver = pending,
            onAllow = { graph.server.approve(pending.deviceId) },
            onDeny = { graph.server.deny(pending.deviceId) },
        )
    }
}

/** The "permission" step: nothing reaches a new device until the user allows it here. */
@Composable
private fun ApprovalDialog(receiver: ReceiverInfo, onAllow: () -> Unit, onDeny: () -> Unit) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text("בקשת חיבור חדשה") },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("המכשיר \"${receiver.name}\" (${receiver.address}) מבקש הרשאה לקבל שידור מהטלפון.")
                Text(
                    receiver.code,
                    fontSize = 40.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 8.sp,
                    modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
                )
                Text("אשר רק אם אותו קוד מוצג על מסך המכשיר.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onAllow) { Text("אפשר") } },
        dismissButton = { TextButton(onClick = onDeny) { Text("דחה") } },
    )
}
