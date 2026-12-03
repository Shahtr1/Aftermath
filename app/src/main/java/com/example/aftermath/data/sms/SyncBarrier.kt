package com.example.aftermath.data.sms

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex

@Singleton
class SyncBarrier @Inject constructor() {
    val mutex = Mutex()
}
