package com.example

import android.app.Application
import com.example.data.ai.InkwellAiEngine
import com.example.data.cloud.CloudSyncRepository
import com.example.data.local.InkwellDatabase
import com.example.data.preferences.PreferencesRepository
import com.example.data.repository.InkwellRepository

class InkwellApplication : Application() {
    lateinit var repository: InkwellRepository
        private set

    override fun onCreate() {
        super.onCreate()
        val database = InkwellDatabase.getInstance(this)
        val prefsRepo = PreferencesRepository(this)
        val aiEngine = InkwellAiEngine()
        val cloudSync = CloudSyncRepository(this)
        repository = InkwellRepository(
            aiEngine = aiEngine,
            dao = database.inkwellDao(),
            prefsRepo = prefsRepo,
            cloudSync = cloudSync
        )
    }
}
