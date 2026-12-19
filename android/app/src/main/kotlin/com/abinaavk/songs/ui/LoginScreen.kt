@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.abinaavk.songs.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.abinaavk.songs.GoogleSignIn
import com.abinaavk.songs.MainActivity
import com.abinaavk.songs.R
import com.abinaavk.songs.core.ApiException
import com.abinaavk.songs.core.AuthConfig
import com.abinaavk.songs.core.Compat
import com.abinaavk.songs.BuildConfig
import com.abinaavk.songs.graph
import kotlinx.coroutines.launch

/** Choose the server, then sign in with email and password or Google, or create an account. */
@Composable
fun LoginScreen(activity: MainActivity) {
    val graph = activity.graph
    val e = LocalEcho.current
    val scope = rememberCoroutineScope()
    val server by graph.server.collectAsState()
    var address by remember { mutableStateOf(server?.toString()?.removePrefix("https://")?.trimEnd('/') ?: "") }
    var config by remember { mutableStateOf<AuthConfig?>(null) }
    var mode by remember { mutableStateOf("signin") } // signin | register | forgot
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var invite by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        activity.incoming.collect {
            if (it is MainActivity.Incoming.SignInError) { error = it.message; activity.incoming.resetReplayCache() }
        }
    }

    fun connect() {
        error = null
        if (!graph.setServer(address)) { error = "That doesn't look like a server address."; return }
        busy = true
        scope.launch {
            try {
                val c = graph.loadConfig()
                config = c
                if (Compat.check(c, BuildConfig.VERSION_CODE) == Compat.Status.APP_TOO_OLD) info = "This app is older than your server supports. Sign in, then update it."
            } catch (ex: ApiException) {
                error = if (ex.code == "bad_response") "No Songs server answered at that address." else ex.message
            } finally { busy = false }
        }
    }

    fun signIn() {
        error = null; busy = true
        scope.launch {
            try {
                val u = when (mode) {
                    "register" -> graph.api.register(email.trim(), password, name.trim(), invite.trim())
                    else -> graph.api.login(email.trim(), password)
                }
                if (u != null) graph.signedIn(u) else error = "The server didn't sign you in. Try again."
            } catch (ex: ApiException) { error = ex.message } finally { busy = false }
        }
    }

    fun forgot() {
        error = null; busy = true
        scope.launch {
            try { graph.api.requestReset(email.trim()); info = "If that email has an account, a reset link is on its way."; mode = "signin" }
            catch (ex: ApiException) { error = ex.message } finally { busy = false }
        }
    }

    Column(
        Modifier.fillMaxSize().background(e.bg).systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(40.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_stat_songs), null, tint = e.text, modifier = Modifier.size(44.dp))
            Spacer(Modifier.width(10.dp))
            Text("Songs", fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 40.sp, color = e.text)
        }
        Spacer(Modifier.height(8.dp))
        Text("Your own music, from your own server.", color = e.muted, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(32.dp))

        val c = config
        if (c == null) {
            OutlinedTextField(
                address, { address = it.trim() }, label = { Text("Server address") }, placeholder = { Text("songs.example.com") },
                singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { connect() }),
            )
            Spacer(Modifier.height(16.dp))
            PrimaryButton("Continue", busy, enabled = address.isNotBlank()) { connect() }
        } else {
            Text(server?.host ?: "", color = e.muted, style = MaterialTheme.typography.labelLarge)
            TextButton(onClick = { config = null; error = null }) { Text("Change server") }
            Spacer(Modifier.height(8.dp))
            if (c.setup_needed) {
                Text("This server has no accounts yet. Create the first admin on the server, then sign in here.", color = e.muted)
            }
            if (mode == "register") {
                OutlinedTextField(name, { name = it.take(60) }, label = { Text("Your name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
            }
            OutlinedTextField(
                email, { email = it.trim() }, label = { Text("Email") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
            )
            if (mode != "forgot") {
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    password, { password = it }, label = { Text("Password") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (email.isNotBlank() && password.isNotBlank()) signIn() }),
                )
            }
            if (mode == "register" && c.registration == "invite") {
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(invite, { invite = it.trim() }, label = { Text("Invite code") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            Spacer(Modifier.height(16.dp))
            when (mode) {
                "forgot" -> PrimaryButton("Send reset link", busy, enabled = email.isNotBlank()) { forgot() }
                "register" -> PrimaryButton("Create account", busy, enabled = email.isNotBlank() && password.length >= 8) { signIn() }
                else -> PrimaryButton("Sign in", busy, enabled = email.isNotBlank() && password.isNotBlank()) { signIn() }
            }
            if (c.google && mode != "forgot") {
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = { error = null; GoogleSignIn.start(activity) }, modifier = Modifier.fillMaxWidth().height(50.dp)) {
                    Text("Continue with Google", color = e.text)
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.Center) {
                if (mode != "signin") TextButton(onClick = { mode = "signin"; error = null }) { Text("Back to sign in") }
                if (mode == "signin") TextButton(onClick = { mode = "forgot"; error = null }) { Text("Forgot password?") }
                if (mode == "signin" && c.registration != "closed") TextButton(onClick = { mode = "register"; error = null }) { Text("Create account") }
            }
        }
        error?.let { Spacer(Modifier.height(12.dp)); Text(it, color = e.danger, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("login-error")) }
        info?.let { Spacer(Modifier.height(12.dp)); Text(it, color = e.ok, style = MaterialTheme.typography.bodyMedium) }
    }
}

@Composable
private fun PrimaryButton(text: String, busy: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val e = LocalEcho.current
    Button(
        onClick = onClick, enabled = enabled && !busy, modifier = Modifier.fillMaxWidth().height(50.dp),
        colors = ButtonDefaults.buttonColors(containerColor = e.mustard, contentColor = e.mustardInk),
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(22.dp), color = e.mustardInk, strokeWidth = 2.dp) else Text(text, fontWeight = FontWeight.Bold)
    }
}
