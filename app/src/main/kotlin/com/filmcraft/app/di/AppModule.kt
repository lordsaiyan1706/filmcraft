package com.filmcraft.app.di

import android.content.Context
import android.hardware.camera2.CameraManager
import com.filmcraft.gpu.PreviewRenderer
import com.filmcraft.gpu.StillRenderer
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

    /** Separate GL context/thread for full-resolution processing. */
    @Provides
    @Singleton
    fun stillRenderer(): StillRenderer = StillRenderer()
}
