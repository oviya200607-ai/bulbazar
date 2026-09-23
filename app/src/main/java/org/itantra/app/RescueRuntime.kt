package org.itantra.app

import android.app.Application
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import org.itantra.app.ui.ITantraViewModel

/** Process-scoped runtime: closing an Activity must not tear down a rescue link. */
object RescueRuntime : ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()
    fun model(application: Application): ITantraViewModel = ViewModelProvider(
        this, ViewModelProvider.AndroidViewModelFactory.getInstance(application)
    )[ITantraViewModel::class.java]
}
