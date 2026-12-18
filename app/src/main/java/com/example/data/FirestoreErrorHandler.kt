package com.example.data

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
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

fun handleFirestoreError(
    exception: Throwable,
    operationType: OperationType,
    path: String?,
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
    Log.e("FirestoreError", json.toString(), exception)
    return info
}
