package com.hexis.bi

import com.hexis.bi.data.telemetry.MarketingAnalytics
import android.app.Activity
import android.app.Application
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory
import com.google.firebase.crashlytics.FirebaseCrashlytics
import com.google.firebase.firestore.FirebaseFirestore
import com.hexis.bi.R
import com.hexis.bi.data.health.access.HealthDataGate
import com.hexis.bi.data.terra.TerraSdkSync
import com.hexis.bi.data.subscription.billing.CurrentActivityProvider
import com.hexis.bi.data.notification.NotificationInboxRepository
import com.hexis.bi.data.reminder.ScanReminderScheduler
import com.hexis.bi.data.scan.PendingScanRepository
import com.hexis.bi.data.scan.ScanPhotoStore
import com.hexis.bi.data.reminder.ScanReminderWorkRunner
import com.hexis.bi.data.store.PendingFirestoreCacheWipe
import com.hexis.bi.data.telemetry.Telemetry
import com.hexis.bi.data.user.CountryBackfill
import com.hexis.bi.di.appModule
import com.hexis.bi.utils.CrashlyticsTree
import com.hexis.bi.utils.SystemNotificationHelper
import com.hexis.bi.utils.constants.AnimationConstants
import com.look.camera.sdk.SdkActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.Collections
import java.util.WeakHashMap
import org.koin.android.ext.koin.androidContext
import org.koin.android.ext.koin.androidLogger
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import org.koin.core.context.startKoin
import timber.log.Timber
import kotlin.system.exitProcess

class App : Application(), KoinComponent {
    private val backfillScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun scanReminderWorkRunner(): ScanReminderWorkRunner = get<ScanReminderWorkRunner>()

    fun scanReminderScheduler(): ScanReminderScheduler = get<ScanReminderScheduler>()

    fun notificationInboxRepository(): NotificationInboxRepository =
        get<NotificationInboxRepository>()

    override fun onCreate() {
        super.onCreate()
        installTerraSdkCrashShield()
        FirebaseCrashlytics.getInstance().isCrashlyticsCollectionEnabled = !BuildConfig.DEBUG
        if (BuildConfig.DEBUG) Timber.plant(Timber.DebugTree())
        else Timber.plant(CrashlyticsTree())
        
        installAppCheck()
        MarketingAnalytics.start(this)
        wipeFirestoreCacheIfPending()

        startKoin {
            androidLogger()
            androidContext(this@App)
            modules(appModule)
        }
        TerraSdkSync.accessCheck = get<HealthDataGate>()::sdkPullRange
        trackSignedInUser()
        resumeScansWhenOnline()
        get<ScanPhotoStore>().clear()
        SystemNotificationHelper.createChannels(this)
        scanReminderScheduler().onNotificationSettingsOrScanChanged()
        registerActivityLifecycleCallbacks(KeepScreenOn)
        registerActivityLifecycleCallbacks(ScanCameraCover)
        registerActivityLifecycleCallbacks(get<CurrentActivityProvider>())
    }

    private fun trackSignedInUser() {
        val telemetry = get<Telemetry>()
        val countryBackfill = get<CountryBackfill>()
        val pendingScans = get<PendingScanRepository>()
        get<FirebaseAuth>().addAuthStateListener { auth ->
            telemetry.identify(auth.currentUser?.uid)
            if (auth.currentUser != null) {
                backfillScope.launch { countryBackfill.run() }
                pendingScans.resumeUnfinished()
            }
        }
    }

    private fun resumeScansWhenOnline() {
        val pendingScans = get<PendingScanRepository>()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = pendingScans.resumeUnfinished()
        }
        try {
            getSystemService(ConnectivityManager::class.java)?.registerDefaultNetworkCallback(callback)
        } catch (e: RuntimeException) {
            Timber.w(e, "Could not watch the network; scans resume when the app is reopened")
        }
    }

    private fun installAppCheck() {
        FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
            if (BuildConfig.DEBUG) {
                DebugAppCheckProviderFactory.getInstance()
            } else {
                PlayIntegrityAppCheckProviderFactory.getInstance()
            },
        )
    }

    private fun wipeFirestoreCacheIfPending() {
        if (!PendingFirestoreCacheWipe.isArmed(this)) return
        FirebaseFirestore.getInstance().clearPersistence().addOnCompleteListener { task ->
            if (task.isSuccessful) {
                PendingFirestoreCacheWipe.disarm(this)
                Timber.i("Cleared the Firestore cache left by the previous account")
            } else {
                Timber.w(task.exception, "Could not clear the Firestore cache; retrying next launch")
            }
        }
    }

    private fun installTerraSdkCrashShield() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            if (throwable.isTerraHealthConnectMissingUserIdCrash()) {
                Timber.e(throwable, "Swallowed Terra SDK Health Connect missing user_id crash")
                FirebaseCrashlytics.getInstance().recordException(throwable)
                return@setDefaultUncaughtExceptionHandler
            }
            if (previous != null) {
                previous.uncaughtException(thread, throwable)
            } else {
                Process.killProcess(Process.myPid())
                exitProcess(10)
            }
        }
    }

    private fun Throwable.isTerraHealthConnectMissingUserIdCrash(): Boolean {
        val rootCause = cause
        return this::class.java.name == "kotlinx.coroutines.CompletionHandlerException" &&
            rootCause is NullPointerException &&
            rootCause.stackTrace.any {
                it.className == "co.tryterra.terra.TerraManager" &&
                    it.methodName.contains("initHealthConnect")
            }
    }
}

private object ScanCameraCover : Application.ActivityLifecycleCallbacks {
    private val covered = Collections.newSetFromMap(WeakHashMap<Activity, Boolean>())

    override fun onActivityStarted(activity: Activity) {
        if (activity !is SdkActivity || !covered.add(activity)) return
        val cover = View(activity).apply { setBackgroundColor(Color.BLACK) }
        activity.addContentView(cover, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        cover.postDelayed(
            {
                cover.animate()
                    .alpha(0f)
                    .setDuration(AnimationConstants.SDK_CAMERA_COVER_FADE_MS)
                    .withEndAction { (cover.parent as? ViewGroup)?.removeView(cover) }
                    .start()
            },
            AnimationConstants.SDK_CAMERA_COVER_HOLD_MS,
        )
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
    override fun onActivityResumed(activity: Activity) {}
    override fun onActivityPaused(activity: Activity) {}
    override fun onActivityStopped(activity: Activity) {}
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
    override fun onActivityDestroyed(activity: Activity) {}
}

private object KeepScreenOn : Application.ActivityLifecycleCallbacks {
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
        if (activity is SdkActivity)
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun onActivityStarted(activity: Activity) {}
    override fun onActivityResumed(activity: Activity) {}
    override fun onActivityPaused(activity: Activity) {}
    override fun onActivityStopped(activity: Activity) {}
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
    override fun onActivityDestroyed(activity: Activity) {}
}
