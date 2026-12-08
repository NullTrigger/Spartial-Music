/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.di

import app.nodes.core.circle.CircleRepository
import app.nodes.core.circle.LocalCircleRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Binds the Circle repository. Phase 1 has only the local implementation;
 * Phase 2 swaps the binding for a networked one without touching the UI.
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class CircleModule {

    @Binds
    @Singleton
    abstract fun bindCircleRepository(impl: LocalCircleRepository): CircleRepository
}
