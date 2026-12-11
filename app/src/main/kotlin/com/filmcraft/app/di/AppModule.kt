package com.filmcraft.app.di

import android.content.Context
import android.hardware.camera2.CameraManager
import com.filmcraft.gpu.PreviewRenderer
import com.filmcraft.gpu.StillRenderer
import com.filmcraft.storage.recipes.LutCache
import com.filmcraft.storage.recipes.RecipeStore
import com.filmcraft.storage.sources.SourceStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    @Provides
    @Singleton
    fun context(@ApplicationContext c: Context): Context = c

    @Provides
    @Singleton
    fun cameraManager(@ApplicationContext c: Context): CameraManager = c.getSystemService(CameraManager::class.java)

    /** One preview renderer (GL thread + camera SurfaceTexture) for the process lifetime. */
    @Provides
    @Singleton
    fun previewRenderer(): PreviewRenderer = PreviewRenderer()

    /** User recipe library (app-private storage). Loaded lazily off the main thread. */
    @Provides
    @Singleton
    fun recipeStore(@ApplicationContext c: Context): RecipeStore = RecipeStore(java.io.File(c.filesDir, "recipes"))

    /** Baked LUTs keyed by compiled parameters + engine version (cache dir: the OS may clear it). */
    @Provides
    @Singleton
    fun lutCache(@ApplicationContext c: Context): LutCache = LutCache(java.io.File(c.cacheDir, "luts"))

    /** Unprocessed sources for re-rendering (app-private; budget applied from settings). */
    @Provides
    @Singleton
    fun sourceStore(@ApplicationContext c: Context): SourceStore =
        SourceStore(java.io.File(c.filesDir, "sources"), budgetBytes = 1024L * 1024 * 1024)

    /** Separate GL context/thread for full-resolution processing. */
    @Provides
    @Singleton
    fun stillRenderer(): StillRenderer = StillRenderer()
}
