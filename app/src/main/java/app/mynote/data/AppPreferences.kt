package app.mynote.data

import android.content.Context
import app.mynote.ui.theme.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 仅存放非敏感界面偏好（主题、视图、排序、应用锁开关）。
 * 严禁写入正文、标题、文件名、密码或任何密钥材料。
 */
data class UiPreferences(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val isGrid: Boolean = false,
    val sortField: SortField = SortField.MODIFIED,
    val sortAscending: Boolean = false,
    val appLockEnabled: Boolean = false,
)

class AppPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(load())
    val state: StateFlow<UiPreferences> = _state.asStateFlow()

    private fun load(): UiPreferences = UiPreferences(
        themeMode = prefs.getString(KEY_THEME, ThemeMode.SYSTEM.name)
            ?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
            ?: ThemeMode.SYSTEM,
        isGrid = prefs.getBoolean(KEY_GRID, false),
        sortField = prefs.getString(KEY_SORT_FIELD, SortField.MODIFIED.name)
            ?.let { runCatching { SortField.valueOf(it) }.getOrNull() }
            ?: SortField.MODIFIED,
        sortAscending = prefs.getBoolean(KEY_SORT_ASC, false),
        appLockEnabled = prefs.getBoolean(KEY_APP_LOCK, false),
    )

    fun setThemeMode(mode: ThemeMode) {
        prefs.edit().putString(KEY_THEME, mode.name).apply()
        _state.value = _state.value.copy(themeMode = mode)
    }

    fun setGrid(isGrid: Boolean) {
        prefs.edit().putBoolean(KEY_GRID, isGrid).apply()
        _state.value = _state.value.copy(isGrid = isGrid)
    }

    fun toggleSort(field: SortField) {
        val current = _state.value
        val nextAsc = if (current.sortField == field) !current.sortAscending else false
        prefs.edit()
            .putString(KEY_SORT_FIELD, field.name)
            .putBoolean(KEY_SORT_ASC, nextAsc)
            .apply()
        _state.value = current.copy(sortField = field, sortAscending = nextAsc)
    }

    fun setAppLockEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_APP_LOCK, enabled).apply()
        _state.value = _state.value.copy(appLockEnabled = enabled)
    }

    companion object {
        private const val PREFS_NAME = "mynote_ui_prefs"
        private const val KEY_THEME = "theme_mode"
        private const val KEY_GRID = "is_grid"
        private const val KEY_SORT_FIELD = "sort_field"
        private const val KEY_SORT_ASC = "sort_ascending"
        private const val KEY_APP_LOCK = "app_lock_enabled"
    }
}
