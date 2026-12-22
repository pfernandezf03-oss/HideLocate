package com.example.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.Login
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.example.R
import com.example.ui.theme.AppPalette
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.Firebase
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

tailrec fun Context?.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

suspend fun signOutWithCredentialClear(context: Context) {
    withContext(NonCancellable) {
        Firebase.auth.signOut()
        runCatching {
            CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest())
        }
    }
}

private suspend fun signInWithGoogleCredential(
    context: Context,
    silentOnly: Boolean
): Result<Unit> {
    val activity = context.findActivity()
        ?: return Result.failure(IllegalStateException("No se encontró la pantalla activa."))
    val credentialManager = CredentialManager.create(activity)
    val webClientId = context.getString(R.string.default_web_client_id)

    val request = if (silentOnly) {
        val option = GetGoogleIdOption.Builder()
            .setServerClientId(webClientId)
            .setFilterByAuthorizedAccounts(true)
            .setAutoSelectEnabled(true)
            .build()
        GetCredentialRequest.Builder().addCredentialOption(option).build()
    } else {
        val option = GetSignInWithGoogleOption.Builder(webClientId).build()
        GetCredentialRequest.Builder().addCredentialOption(option).build()
    }

    return try {
        val response = credentialManager.getCredential(context = activity, request = request)
        val credential = response.credential
        if (credential is CustomCredential &&
            credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
        ) {
            val googleCred = GoogleIdTokenCredential.createFrom(credential.data)
            val firebaseCred = GoogleAuthProvider.getCredential(googleCred.idToken, null)
            Firebase.auth.signInWithCredential(firebaseCred).await()
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException("Credencial de Google no reconocida."))
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: GetCredentialCancellationException) {
        Result.failure(e)
    } catch (e: NoCredentialException) {
        Result.failure(e)
    } catch (e: GetCredentialException) {
        Result.failure(e)
    } catch (e: Exception) {
        Result.failure(e)
    }
}

@Composable
fun AuthScreen(
    onSignedIn: (displayName: String?) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isSigningIn by remember { mutableStateOf(false) }
    var attemptedSilent by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        if (!attemptedSilent) {
            attemptedSilent = true
            isSigningIn = true
            val res = signInWithGoogleCredential(context, silentOnly = true)
            isSigningIn = false
            res.onSuccess {
                onSignedIn(Firebase.auth.currentUser?.displayName)
            }
        }
    }

    val palette = AppPalette.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(palette.bgTopGradient, palette.bg, palette.bgBottomGradient),
                    radius = 900f
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 480.dp)
                .padding(horizontal = 22.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Hero Radar Banner
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .border(1.dp, palette.green.copy(alpha = 0.35f), RoundedCornerShape(28.dp))
            ) {
                Image(
                    painter = painterResource(id = R.drawable.img_hero_radar_1797618709314),
                    contentDescription = "Radar táctico de HideLocate",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color(0x1A0B1218), Color(0x660B1218), Color(0xF5081016))
                            )
                        )
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Color(0xFF0B1117).copy(alpha = 0.78f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF35E694).copy(alpha = 0.45f)),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(14.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF35E694))
                        )
                        Text(
                            text = "RADAR GPS EN VIVO",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF35E694)
                        )
                    }
                }
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(18.dp)
                ) {
                    Text(
                        text = "HideLocate",
                        style = MaterialTheme.typography.displayLarge,
                        color = Color(0xFFEAF2F6)
                    )
                    Text(
                        text = "Juega por todo un centro comercial o ciudad sin límite de distancia",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFFEAF2F6).copy(alpha = 0.88f)
                    )
                }
            }

            Spacer(Modifier.height(20.dp))

            Surface(
                shape = RoundedCornerShape(20.dp),
                color = palette.surface,
                border = androidx.compose.foundation.BorderStroke(1.dp, palette.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    AuthFeatureRow(
                        icon = Icons.Filled.CloudDone,
                        tint = palette.green,
                        text = "Conexión en la nube por 4G/5G o cualquier Wi-Fi"
                    )
                    AuthFeatureRow(
                        icon = Icons.Filled.GpsFixed,
                        tint = palette.cyan,
                        text = "Salas globales con código de 5 dígitos o QR"
                    )
                    AuthFeatureRow(
                        icon = Icons.Filled.RecordVoiceOver,
                        tint = palette.coral,
                        text = "Walkie-talkie instantáneo, chat general y por equipo"
                    )
                }
            }

            Spacer(Modifier.height(22.dp))

            if (!errorMessage.isNullOrBlank()) {
                Text(
                    text = errorMessage.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.coral,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(bottom = 12.dp)
                )
            }

            Button(
                onClick = {
                    if (isSigningIn) return@Button
                    errorMessage = null
                    isSigningIn = true
                    scope.launch {
                        val res = signInWithGoogleCredential(context, silentOnly = false)
                        isSigningIn = false
                        res.fold(
                            onSuccess = {
                                onSignedIn(Firebase.auth.currentUser?.displayName)
                            },
                            onFailure = { err ->
                                errorMessage = when (err) {
                                    is GetCredentialCancellationException ->
                                        "Inicio de sesión cancelado."
                                    is NoCredentialException ->
                                        "No hay cuentas de Google disponibles en este dispositivo."
                                    else ->
                                        "No se pudo iniciar sesión con Google. Inténtalo de nuevo."
                                }
                            }
                        )
                    }
                },
                enabled = !isSigningIn,
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.green,
                    contentColor = palette.onGreen
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .testTag("google_sign_in_button")
            ) {
                if (isSigningIn) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.5.dp,
                        color = palette.onGreen
                    )
                } else {
                    Icon(Icons.Filled.Login, contentDescription = null)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "Continuar con Google",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            Text(
                text = "Solo usamos tu cuenta de Google para conectar tu posición y tus salas privadas de juego.",
                style = MaterialTheme.typography.labelSmall,
                color = palette.textMuted,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun AuthFeatureRow(
    icon: ImageVector,
    tint: Color,
    text: String
) {
    val palette = AppPalette.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = palette.text
        )
    }
}
