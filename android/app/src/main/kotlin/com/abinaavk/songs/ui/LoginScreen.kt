package com.abinaavk.songs.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.abinaavk.songs.BuildConfig
import com.abinaavk.songs.GoogleSignIn
import com.abinaavk.songs.MainActivity
import com.abinaavk.songs.R
import com.abinaavk.songs.core.ApiException
import com.abinaavk.songs.core.AuthConfig
import com.abinaavk.songs.core.Compat
import com.abinaavk.songs.graph
import kotlinx.coroutines.launch

/**
 * Sign-in. Songs has one server (songs.abinaavk.com), so there is no address to type: "Continue with Google"
 * comes first, and email and password are one tap away. New Google accounts wait for the admin's approval once.
 */
@Composable
fun LoginScreen(activity: MainActivity) {
    val graph = activity.graph
    val e = LocalEcho.current
    val scope = rememberCoroutineScope()
    val server by graph.server.collectAsState()
    var config by remember { mutableStateOf<AuthConfig?>(null) }
    var configError by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var withEmail by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        activity.incoming.collect {
            if (it is MainActivity.Incoming.SignInError) {
                if (it.message.startsWith("Thanks for signing up")) { info = it.message; error = null } else error = it.message
                activity.incoming.resetReplayCache()
            }
        }
    }
    LaunchedEffect(server, retry) {
        config = null; configError = null
        try {
            val c = graph.loadConfig()
            config = c
            if (Compat.check(c, BuildConfig.VERSION_CODE) == Compat.Status.APP_TOO_OLD) info = "This app is older than Songs supports. Sign in, then update it."
        } catch (ex: ApiException) {
            configError = if (ex.isNetwork) "Can't reach Songs. Check your connection." else ex.message
        }
    }

    val keyboardOnLogin = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    fun signIn() {
        error = null; busy = true
        keyboardOnLogin?.hide()
        scope.launch {
            try {
                val u = graph.api.login(email.trim(), password)
                if (u != null) graph.signedIn(u) else error = "Songs didn't sign you in. Try again."
            } catch (ex: ApiException) { error = ex.message } finally { busy = false }
        }
    }

    Column(
        Modifier.fillMaxSize().background(e.bg).systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(72.dp))
        Icon(painterResource(R.drawable.ic_stat_songs), null, tint = e.text, modifier = Modifier.size(48.dp))
        Spacer(Modifier.height(16.dp))
        Text("Your music,\nall in one place.", color = e.text, style = MaterialTheme.typography.headlineMedium.copy(fontSize = 32.sp, lineHeight = 38.sp),
            textAlign = TextAlign.Center)
        Spacer(Modifier.height(40.dp))
        val c = config
        when {
            configError != null -> {
                Text(configError.orEmpty(), color = e.muted, textAlign = TextAlign.Center)
                Spacer(Modifier.height(12.dp))
                OutlinedButton(onClick = { retry++ }) { Text("Try again", color = e.text) }
            }
            c == null -> CircularProgressIndicator(color = e.muted, strokeWidth = 3.dp)
            else -> {
                if (c.setup_needed) Text("Songs isn't set up yet. The admin creates the first account on the server.", color = e.muted, textAlign = TextAlign.Center)
                if (c.google) {
                    GoogleButton("Continue with Google", enabled = !busy) { error = null; info = null; GoogleSignIn.start(activity) }
                    if (!withEmail) TextButton(onClick = { withEmail = true }, modifier = Modifier.padding(top = 8.dp).testTag("use-email")) {
                        Text("Use email and password instead", color = e.muted, fontWeight = FontWeight.SemiBold)
                    }
                }
                if (!c.google || withEmail) {
                    if (c.google) Spacer(Modifier.height(20.dp))
                    val fieldColors = OutlinedTextFieldDefaults.colors(focusedBorderColor = e.text, unfocusedBorderColor = e.muted, focusedLabelColor = e.text, cursorColor = e.text)
                    OutlinedTextField(
                        email, { email = it.trim() }, label = { Text("Email") }, singleLine = true, modifier = Modifier.fillMaxWidth(), colors = fieldColors,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        password, { password = it }, label = { Text("Password") }, singleLine = true, modifier = Modifier.fillMaxWidth(), colors = fieldColors,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { if (email.isNotBlank() && password.isNotBlank()) signIn() }),
                    )
                    Spacer(Modifier.height(18.dp))
                    Button(
                        onClick = { signIn() }, enabled = !busy && email.isNotBlank() && password.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = e.mustard, contentColor = e.mustardInk),
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                    ) {
                        if (busy) CircularProgressIndicator(Modifier.size(22.dp), color = e.mustardInk, strokeWidth = 2.dp)
                        else Text("Log in", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    }
                }
                if (c.google && c.registration != "closed") {
                    Spacer(Modifier.height(32.dp))
                    Text("Don't have an account?", color = e.muted)
                    Text(
                        if (c.registration == "approval") "Continue with Google to ask for one. The admin approves new accounts once."
                        else "Continue with Google to create one.",
                        color = e.text, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
        error?.let { Spacer(Modifier.height(16.dp)); Text(it, color = e.danger, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, modifier = Modifier.testTag("login-error")) }
        info?.let {
            Spacer(Modifier.height(16.dp))
            Text(it, color = e.text, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().background(e.elev, RoundedCornerShape(12.dp)).padding(14.dp))
        }
        // Signing in (or signing up with Google) means agreeing to the terms: say so, with both pages a tap away.
        Spacer(Modifier.height(28.dp))
        Text("By continuing you agree to the Terms and the Privacy page.", color = e.muted, textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("login-consent"))
        Row {
            TextButton(onClick = { openPage(activity, graph.api.url("terms").toString()) }) { Text("Terms", color = e.text) }
            TextButton(onClick = { openPage(activity, graph.api.url("privacy").toString()) }) { Text("Privacy", color = e.text) }
        }
        Spacer(Modifier.height(24.dp))
    }
}

/** Opens a page of the Songs website in the phone's browser. */
private fun openPage(activity: MainActivity, url: String) {
    runCatching { activity.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) }
}

/** A pill-shaped "Continue with Google" button with the Google G. */
@Composable
private fun GoogleButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    val e = LocalEcho.current
    OutlinedButton(
        onClick = onClick, enabled = enabled, shape = CircleShape, border = BorderStroke(1.5.dp, e.muted),
        modifier = Modifier.fillMaxWidth().height(54.dp).testTag("google-btn"),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GoogleG(Modifier.size(20.dp))
            Spacer(Modifier.width(14.dp))
            Text(text, color = e.text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }
    }
}

/** The four-colour Google "G", drawn as arcs so no image file is needed. */
@Composable
private fun GoogleG(modifier: Modifier) {
    Canvas(modifier) {
        val w = size.minDimension
        val stroke = w * 0.2f
        val inset = stroke / 2
        val arc = Size(w - stroke, w - stroke)
        val tl = Offset(inset, inset)
        val st = Stroke(width = stroke)
        drawArc(Color(0xFFEA4335), 200f, 110f, false, tl, arc, style = st)  // red, top
        drawArc(Color(0xFFFBBC05), 135f, 70f, false, tl, arc, style = st)   // yellow, left
        drawArc(Color(0xFF34A853), 45f, 95f, false, tl, arc, style = st)    // green, bottom
        drawArc(Color(0xFF4285F4), -20f, 68f, false, tl, arc, style = st)   // blue, right
        drawRect(Color(0xFF4285F4), Offset(w / 2, w / 2 - stroke / 2), Size(w / 2 - inset / 2, stroke))
    }
}
