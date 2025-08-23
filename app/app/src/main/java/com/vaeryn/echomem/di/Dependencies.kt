package com.vaeryn.echomem.di

import android.content.Context
import android.content.SharedPreferences
import androidx.room.Room
import com.vaeryn.echomem.core.AppPreferences
import com.vaeryn.echomem.data.AppDatabase
import com.vaeryn.echomem.data.DataSynchronizer
import com.vaeryn.echomem.core.ConnectionManager
import com.vaeryn.echomem.core.Recorder
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File
import javax.inject.Qualifier
import javax.inject.Singleton

/* ---------- Qualifier for our custom scope ---------- */
@Qualifier
@Retention(AnnotationRetention.RUNTIME)
annotation class ApplicationScope

/* ---------- All app-level dependencies ---------- */
@Module
@InstallIn(SingletonComponent::class)
object Dependencies {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext ctx: Context): AppDatabase =
        Room.databaseBuilder(
            ctx,
            AppDatabase::class.java,
            "echomem.db"
        ).fallbackToDestructiveMigration(true).build()

    @Provides
    @Singleton
    fun provideSharedPreferences(
        @ApplicationContext context: Context
    ): SharedPreferences =
        context.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)

    @Provides
    @Singleton
    fun provideAppPreferences(prefs: SharedPreferences): AppPreferences =
        AppPreferences(prefs)

    @Provides
    @Singleton
    fun provideConnectionManager(
        @ApplicationContext ctx: Context,
        prefs: AppPreferences,
        @ApplicationScope scope: CoroutineScope
    ): ConnectionManager =
        ConnectionManager(ctx, prefs, scope)

    @Provides
    @Singleton
    @ApplicationScope
    fun provideApplicationScope(): CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Provides
    @Singleton
    fun provideDataSynchronizer(
        db: AppDatabase,
        connMgr: ConnectionManager,
        prefs: AppPreferences,
        @ApplicationScope scope: CoroutineScope
    ): DataSynchronizer =
        DataSynchronizer(db, connMgr, scope, prefs)

    @Provides
    @Singleton
    fun provideRecorder(
        prefs: AppPreferences,
        @ApplicationContext ctx: Context,
    ) : Recorder = Recorder(ctx.filesDir, prefs, ctx)
}
