package com.loghub.suite.installer

import android.content.Intent
import com.loghub.suite.data.model.SuiteAppId
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

sealed interface InstallSessionEvent {
    val appId: SuiteAppId

    data class PendingUserConfirmation(
        override val appId: SuiteAppId,
        val confirmIntent: Intent,
        val isBackground: Boolean
    ) : InstallSessionEvent

    data class Succeeded(
        override val appId: SuiteAppId,
        val targetPackageId: String,
        val versionCode: Long,
        val isBackground: Boolean
    ) : InstallSessionEvent

    data class Failed(
        override val appId: SuiteAppId,
        val statusCode: Int,
        val message: String,
        val isBackground: Boolean
    ) : InstallSessionEvent
}

object InstallEventBus {

    internal const val EVENT_BUFFER_CAPACITY = 64

    private val _events = MutableSharedFlow<InstallSessionEvent>(
        extraBufferCapacity = EVENT_BUFFER_CAPACITY
    )
    val events: SharedFlow<InstallSessionEvent> = _events.asSharedFlow()

    @Volatile
    var isUiVisible: Boolean = false

    fun emit(event: InstallSessionEvent) {
        _events.tryEmit(event)
    }
}
