package eu.kanade.tachiyomi.ui.player

import android.util.AtomicFile
import androidx.core.util.writeBytes
import `is`.xyz.mpv.MPV
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import logcat.LogPriority
import tachiyomi.anime.domain.custombuttons.interactor.CreateCustomButton
import tachiyomi.anime.domain.custombuttons.interactor.DeleteCustomButton
import tachiyomi.anime.domain.custombuttons.interactor.GetCustomButtons
import tachiyomi.anime.domain.custombuttons.interactor.ToggleFavoriteCustomButton
import tachiyomi.anime.domain.custombuttons.interactor.UpdateCustomButton
import tachiyomi.anime.domain.custombuttons.model.CustomButton
import tachiyomi.anime.domain.custombuttons.model.CustomButtonUpdate
import tachiyomi.anime.domain.custombuttons.repository.CustomButtonRepository
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.system.logcat
import uy.kohesive.injekt.Injekt
import java.io.File

private fun CustomButton.message(longPress: Boolean = false) = "call_button_$id" + if (longPress) "_long" else ""

internal fun CustomButton.scriptCommand(longPress: Boolean = false) = arrayOf("script-message", message(longPress))

fun CustomButton.execute(mpv: MPV) = mpv.command(*scriptCommand())

fun CustomButton.executeLongPress(mpv: MPV) = mpv.command(*scriptCommand(longPress = true))

/** Keep startup locals in the closure of both actions, just like the upstream custombuttons.lua. */
internal fun buttonScripts(buttons: List<CustomButton>): String {
    val primary = buttons.firstOrNull { it.isFavorite }?.id ?: -1
    val scripts = buttons.associate { button ->
        button.message() to buildString {
            appendLine("local aniyomi = require 'aniyomi'")
            appendLine(button.getButtonOnStartup(primary))
            appendLine("return function()")
            appendLine(button.getButtonContent(primary))
            appendLine("end, function()")
            appendLine(button.getButtonLongPressContent(primary))
            appendLine("end")
        }
    }
    return Json.encodeToString(scripts)
}

internal const val BUTTONS_PROPERTY = "user-data/aniyomi/buttons"

/**
 * MPV loads this small dispatcher once. An edit replaces only that button's handlers.
 * A syntax error in a user script must not disable other buttons or fail video startup.
 */
private val dispatcher = """
    local utils = require 'mp.utils'
    local helper = mp.find_config_file('scripts/aniyomi.lua')
    if helper then package.path = helper:gsub('aniyomi%.lua$', '?.lua') .. ';' .. package.path end
    local active = {}
    local function guarded(action)
        return function(...)
            local ok, err = pcall(action, ...)
            if not ok then mp.osd_message(tostring(err)) end
        end
    end
    local function install(name, code)
        -- A button can observe the intro length on startup. Drop that observer
        -- when the button changes, otherwise its old script can still change the UI.
        local observers = {}
        local api = setmetatable({}, { __index = mp })
        function api.observe_property(prop, format, fn)
            local observer = observers[fn] or guarded(fn)
            observers[fn] = observer
            mp.observe_property(prop, format, observer)
        end
        function api.unobserve_property(fn)
            if observers[fn] then mp.unobserve_property(observers[fn]) end
            observers[fn] = nil
        end
        local function cleanup()
            for _, fn in pairs(observers) do mp.unobserve_property(fn) end
        end
        local env = setmetatable({mp = api}, { __index = _G })
        local chunk, err
        if setfenv and loadstring then
            chunk, err = loadstring(code, name)
            if chunk then setfenv(chunk, env) end
        else
            chunk, err = load(code, name, 't', env)
        end
        if not chunk then
            mp.osd_message(tostring(err))
            return
        end
        local ok, click, hold = pcall(chunk)
        if not ok or type(click) ~= 'function' or type(hold) ~= 'function' then
            cleanup()
            mp.osd_message(tostring(click))
            return
        end
        mp.register_script_message(name, guarded(click))
        mp.register_script_message(name .. '_long', guarded(hold))
        active[name] = {code = code, cleanup = cleanup}
    end
    -- The string format JSON-quotes user-data values. Read the original JSON string instead.
    mp.observe_property('$BUTTONS_PROPERTY', 'native', function(_, json)
        if type(json) ~= 'string' then return end
        local entries = utils.parse_json(json)
        if type(entries) ~= 'table' then return end
        for name, button in pairs(active) do
            if entries[name] ~= button.code then
                button.cleanup()
                mp.unregister_script_message(name)
                mp.unregister_script_message(name .. '_long')
                active[name] = nil
            end
        end
        for name, code in pairs(entries) do
            if not active[name] and type(code) == 'string' then install(name, code) end
        end
    end)
""".trimIndent()

private val dispatcherLock = Mutex()

internal suspend fun installButtonDispatcher(directory: File) = withIOContext {
    // Rapid launches can finish preparing the same configuration directory concurrently.
    dispatcherLock.withLock {
        val file = directory.resolve("scripts/zoukan_buttons.lua")
        if (!file.isFile || file.readText() != dispatcher) {
            AtomicFile(file).writeBytes(dispatcher.encodeToByteArray())
        }
    }
}

internal class PlayerButtons {
    private val repository by lazy {
        Injekt.getInstanceOrNull<CustomButtonRepository>(CustomButtonRepository::class.java)
    }

    fun observe(): Flow<List<CustomButton>> {
        val query = Injekt.getInstanceOrNull<GetCustomButtons>(GetCustomButtons::class.java)
            ?: repository?.let(::GetCustomButtons)
        return query?.subscribeAll() ?: flowOf(emptyList())
    }

    suspend fun save(button: CustomButton): Boolean = edit { repo ->
        if (button.id < 0) {
            CreateCustomButton(repo).await(button.name.trim(), button.content, button.longPressContent, button.onStartup) ==
                CreateCustomButton.Result.Success
        } else {
            val update = CustomButtonUpdate(
                id = button.id,
                name = button.name.trim(),
                content = button.content,
                longPressContent = button.longPressContent,
                onStartup = button.onStartup,
            )
            UpdateCustomButton(repo).await(listOf(update)) == UpdateCustomButton.Result.Success
        }
    }

    suspend fun delete(button: CustomButton): Boolean = edit {
        DeleteCustomButton(it).await(button.id) == DeleteCustomButton.Result.Success
    }

    suspend fun togglePrimary(button: CustomButton): Boolean = edit {
        ToggleFavoriteCustomButton(it).await(button) == ToggleFavoriteCustomButton.Result.Success
    }

    private suspend fun edit(action: suspend (CustomButtonRepository) -> Boolean): Boolean = withIOContext {
        try {
            repository?.let { action(it) } ?: false
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            logcat(LogPriority.ERROR, error) { "Could not save custom button" }
            false
        }
    }
}
