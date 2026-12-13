package com.example.healthdiary.core.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider

/**
 * Мини-фабрика ViewModel без DI-фреймворка.
 *
 * Hilt в проекте нет, поэтому зависимости передаются из
 * AppContainer явно, а фабрика просто вызывает конструктор.
 */
fun <VM : ViewModel> viewModelFactory(
    create: () -> VM
): ViewModelProvider.Factory = object : ViewModelProvider.Factory {

    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        create() as T
}
