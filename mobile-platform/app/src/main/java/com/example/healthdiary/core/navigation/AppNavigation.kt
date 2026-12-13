package com.example.healthdiary.core.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Analytics
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.ui.graphics.vector.ImageVector
import com.example.healthdiary.feature.surveys.domain.SurveysTab

class AppNavigation {

    enum class Screen(
        val route: String,
        val label: String,
        val icon: ImageVector
    ) {

        Home(
            route = "home",
            label = "Главная",
            icon = Icons.Outlined.Home
        ),

        Statistics(
            route = "statistics",
            label = "Статистика",
            icon = Icons.Outlined.BarChart
        ),

        Helper(
            route = "helper",
            label = "Советчик",
            icon = Icons.Outlined.Analytics
        ),

        /*
         * «Опросы» — между «Советчиком» и «Профилем» (v180).
         *
         * v287: подпись сменилась с «Мои опросы» на «Опросы», потому что
         * вкладка стала экраном с двумя разделами — «Мои опросы» и
         * «Мои врачи». Заголовок экрана берётся из того же перечисления
         * ([SurveysTab.SCREEN_TITLE]), чтобы нижняя панель и шапка не
         * разошлись при следующем переименовании.
         */
        MySurveys(
            route = "my-surveys",
            label = SurveysTab.SCREEN_TITLE,
            icon = Icons.Outlined.Folder
        ),

        Profile(
            route = "profile",
            label = "Профиль",
            icon = Icons.Outlined.Person
        ),

        Settings(
            route = "settings",
            label = "Настройки",
            icon = Icons.Outlined.Settings
        )
    }
}
