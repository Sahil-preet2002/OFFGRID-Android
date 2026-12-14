package com.offgrid.messenger

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { OffgridScreen() } }
    }
}

@Composable
private fun OffgridScreen() {
    var draft by remember { mutableStateOf("") }
    val messages = remember { mutableStateListOf<String>() }

    Column(
        modifier = Modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("OFFGRID", style = MaterialTheme.typography.headlineLarge)
        Text("Offline messaging — development prototype")
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text("Prototype status", style = MaterialTheme.typography.titleMedium)
                Text("This build stores messages on this screen only. Phone-to-phone radio transfer and relay are not implemented yet.")
            }
        }
        Text("Messages", style = MaterialTheme.typography.titleMedium)
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(messages) { message ->
                Card(Modifier.fillMaxWidth()) {
                    Text(message, Modifier.padding(12.dp))
                }
            }
        }
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Write a test message") }
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    val value = draft.trim()
                    if (value.isNotEmpty()) {
                        messages.add(value)
                        draft = ""
                    }
                },
                enabled = draft.isNotBlank()
            ) { Text("Add locally") }
            OutlinedButton(onClick = { messages.clear() }, enabled = messages.isNotEmpty()) {
                Text("Clear")
            }
        }
        Text("Next milestone: connect two nearby Android phones without internet.")
    }
}
