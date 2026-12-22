package com.example.data

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import org.json.JSONObject

enum class OperationType(val value: String) {
    CREATE("create"),
    UPDATE("update"),
    DELETE("delete"),
    LIST("list"),
    GET("get"),
    WRITE("write"),
}

data class FirestoreErrorInfo(
    val error: String,
    val operationType: OperationType,
    val path: String?,
    val userId: String?,
    val providerId: String?,
)

fun isTransientFirestoreError(error: Throwable?): Boolean {
    val code = (error as? FirebaseFirestoreException)?.code ?: return false
    return code == FirebaseFirestoreException.Code.UNAVAILABLE ||
        code == FirebaseFirestoreException.Code.DEADLINE_EXCEEDED ||
        code == FirebaseFirestoreException.Code.ABORTED ||
        code == FirebaseFirestoreException.Code.INTERNAL ||
        code == FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED
}

fun isPermissionDeniedError(error: Throwable?): Boolean =
    (error as? FirebaseFirestoreException)?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED

fun isNotFoundError(error: Throwable?): Boolean =
    (error as? FirebaseFirestoreException)?.code == FirebaseFirestoreException.Code.NOT_FOUND

/**
 * Converts technical Firebase/network exceptions into short, friendly Spanish messages
 * so users never see raw SDK strings in banners or join screens.
 */
fun friendlyFirebaseError(error: Throwable?, fallback: String = "Error de conexión. Inténtalo de nuevo."): String {
    if (error == null) return fallback
    if (error is IllegalStateException || error is IllegalArgumentException) {
        val msg = error.message.orEmpty()
        if (msg.isNotBlank() &&
            !msg.contains("PERMISSION_DENIED", ignoreCase = true) &&
            !msg.contains("Firebase", ignoreCase = true) &&
            !msg.contains("Firestore", ignoreCase = true)
        ) {
            return msg
        }
    }
    return when ((error as? FirebaseFirestoreException)?.code) {
        FirebaseFirestoreException.Code.UNAVAILABLE,
        FirebaseFirestoreException.Code.DEADLINE_EXCEEDED ->
            "Sin conexión estable. Revisa tu 4G/5G o Wi-Fi y reintenta."
        FirebaseFirestoreException.Code.PERMISSION_DENIED ->
            "No se pudo acceder a la sala. Comprueba que no se haya cerrado o empezado."
        FirebaseFirestoreException.Code.NOT_FOUND ->
            "La sala ya no está disponible."
        FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED ->
            "Demasiadas peticiones seguidas. Espera un momento."
        FirebaseFirestoreException.Code.UNAUTHENTICATED ->
            "Tu sesión caducó. Vuelve a iniciar sesión con Google."
        FirebaseFirestoreException.Code.ALREADY_EXISTS ->
            "Ese código de sala ya está en uso. Prueba de nuevo."
        FirebaseFirestoreException.Code.ABORTED ->
            "Conflicto temporal al sincronizar. Reintentando..."
        else -> fallback
    }
}

fun handleFirestoreError(
    exception: Throwable,
    operationType: OperationType,
    path: String?,
    expectedTransition: Boolean = false,
): FirestoreErrorInfo {
    val currentUser = Firebase.auth.currentUser
    val info = FirestoreErrorInfo(
        error = exception.message ?: exception.toString(),
        operationType = operationType,
        path = path,
        userId = currentUser?.uid,
        providerId = currentUser?.providerData?.firstOrNull()?.providerId,
    )
    val json = JSONObject().apply {
        put("error", info.error)
        put("operationType", info.operationType.value)
        put("path", info.path ?: JSONObject.NULL)
        put("authInfo", JSONObject().apply {
            put("userId", info.userId ?: JSONObject.NULL)
            put("providerId", info.providerId ?: JSONObject.NULL)
        })
    }
    if (expectedTransition && (isPermissionDeniedError(exception) || isNotFoundError(exception))) {
        Log.w("FirestoreTransition", json.toString())
    } else {
        Log.e("FirestoreError", json.toString(), exception)
    }
    return info
}
