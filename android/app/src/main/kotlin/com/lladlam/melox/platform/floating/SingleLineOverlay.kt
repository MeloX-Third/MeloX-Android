package com.lladlam.melox.platform.floating

import android.view.View
import androidx.lifecycle.*
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner

/** A WindowManager overlay has no Activity to supply Compose's tree owners. */
internal class SingleLineOverlay : SavedStateRegistryOwner {
    override val lifecycle = LifecycleRegistry(this)
    private val controller = SavedStateRegistryController.create(this)
    override val savedStateRegistry get() = controller.savedStateRegistry
    fun attach(root: View) {
        controller.performRestore(null)
        root.setViewTreeLifecycleOwner(this)
        root.setViewTreeSavedStateRegistryOwner(this)
        lifecycle.currentState = Lifecycle.State.RESUMED
    }
    fun dispose() { lifecycle.currentState = Lifecycle.State.DESTROYED }
}
