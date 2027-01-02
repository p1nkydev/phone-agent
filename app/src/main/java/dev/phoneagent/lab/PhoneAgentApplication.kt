package dev.phoneagent.lab

import android.app.Application
import dev.phoneagent.data.*
import dev.phoneagent.diagnostics.DiagnosticsRunner
import dev.phoneagent.domain.*
import dev.phoneagent.shellruntime.ShellRuntime
import dev.phoneagent.telephony.*
import dev.phoneagent.voice.OpenAiVoiceEngine
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin
import org.koin.dsl.module
import org.koin.core.module.dsl.viewModel

class PhoneAgentApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        startKoin {
            androidContext(this@PhoneAgentApplication)
            modules(module {
                single { BridgeStorage(androidContext()) }
                single<SettingsRepository> { get<BridgeStorage>() }
                single<HistoryRepository> { get<BridgeStorage>() }
                single<EventJournal> { LocalJournal(androidContext()) }
                single<TelephonyGateway> { AndroidTelephony(androidContext()) }
                single<VoiceEngine> { OpenAiVoiceEngine() }
                single<MonotonicClock> { AndroidMonotonicClock }
                single { CallRunner(get(), get(), get(), get()) }
                single { BridgeClient() }
                single { RockControl(androidContext()) }
                single { LightControl(androidContext()) }
                single { OpenAiAccessCheck() }
                single { DiagnosticsRunner(androidContext(), get(), get(), get(), get(), get()) }
                viewModel { AgentViewModel(get(), get(), get(), get()) }
            })
        }
        ShellRuntime.initialize(this)
        PersonalScheduler.ensureRecovery(this)
    }
}
