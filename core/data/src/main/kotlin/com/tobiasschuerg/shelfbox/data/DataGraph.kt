package com.tobiasschuerg.shelfbox.data

import android.content.Context
import androidx.room.Room
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.tobiasschuerg.shelfbox.api.AbsApi
import com.tobiasschuerg.shelfbox.data.db.MIGRATION_1_2
import com.tobiasschuerg.shelfbox.data.db.ShelfDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.Cache
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/** App wide singletons, owned by the Application. */
class DataGraph(context: Context, defaultSettings: PlaybackSettings = PlaybackSettings()) {

    private val appContext = context.applicationContext

    val accounts = AccountStore(appContext)
    val settings = Settings(appContext, defaultSettings)

    val okHttp: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .cache(Cache(File(appContext.cacheDir, "http"), 50L * 1024 * 1024))
        .build()

    val api = AbsApi(accounts, okHttp)

    val database: ShelfDatabase = Room.databaseBuilder(appContext, ShelfDatabase::class.java, "shelfbox.db")
        // Downloads live in the database, so no destructive migrations
        .addMigrations(MIGRATION_1_2)
        .build()

    /** Background work that outlives single screens, like refreshing outdated lists. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val repository = Repository(api, database, scope)

    /** Sends queued progress as soon as there is a network connection. */
    fun scheduleProgressSync() {
        val request = OneTimeWorkRequestBuilder<ProgressSyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(appContext).enqueueUniqueWork("progress-sync", ExistingWorkPolicy.REPLACE, request)
    }
}

interface DataGraphOwner {
    val dataGraph: DataGraph
}

val Context.dataGraph: DataGraph get() = (applicationContext as DataGraphOwner).dataGraph

class ProgressSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (applicationContext.dataGraph.accounts.account.value == null) return Result.success()
        return if (applicationContext.dataGraph.repository.flushPendingProgress()) Result.success() else Result.retry()
    }
}
