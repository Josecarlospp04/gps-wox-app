package pe.soltelematic.mobile.debug.probe

import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import org.koin.android.ext.android.inject
import pe.soltelematic.mobile.BuildConfig

private const val TAG = "CommandsProbe"
private const val LOG_CHUNK = 3000

/**
 * SOLO DEBUG, SOLO LECTURA. Sonda de contrato de comandos con la sesión ya iniciada en la app
 * (no pide ni guarda credenciales). Únicamente hace peticiones GET:
 *   - devices                      -> lista id/nombre (extra "list=1")
 *   - device/{id}                  -> claves de "data" y sensores (nombre/tipo), para deducir marca/modelo
 *   - commands?connection=gprs&device_id={id}  -> respuesta cruda completa
 * NUNCA llama a POST commands: este archivo no referencia ningún método de envío.
 *
 * Uso (ver tools/debug/commands_probe.py): extra "ids" = "12,34,56" o "list" = "1".
 * Resultado por logcat, etiqueta CommandsProbe. No se guarda nada en disco desde aquí.
 */
class CommandsProbeActivity : ComponentActivity() {

    private val client: OkHttpClient by inject()
    private val json = Json { prettyPrint = true }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        check(BuildConfig.DEBUG) { "CommandsProbeActivity solo debe usarse en builds de debug" }
        setContent { MaterialTheme { Text("Sonda de comandos (solo lectura): ver logcat, etiqueta $TAG") } }

        val ids = intent.getStringExtra("ids")?.split(',')?.mapNotNull { it.trim().toIntOrNull() }.orEmpty()
        val list = intent.getStringExtra("list") == "1"
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                if (list) listFleet()
                ids.forEach { probeUnit(it) }
                log("PROBE_DONE")
            }
        }
    }

    // Único punto de red de la sonda: GET, nada más. Devuelve (código HTTP, cuerpo).
    private fun get(relative: String): Pair<Int, String> {
        val request = Request.Builder().url(BuildConfig.BASE_URL + relative).get().build()
        return client.newCall(request).execute().use { it.code to it.body?.string().orEmpty() }
    }

    private fun listFleet() {
        val (code, body) = runCatching { get("devices") }.getOrElse { log("LIST_ERROR ${it.message}"); return }
        if (code != 200) { log("LIST_HTTP $code (¿sesión iniciada en la app?)"); return }
        val items = (runCatching { json.parseToJsonElement(body) }.getOrNull() as? JsonObject)?.get("data") as? JsonArray
        if (items == null) { log("LIST_UNEXPECTED_SHAPE ${body.take(200)}"); return }
        log("LIST count=${items.size} (solo página 1)")
        items.forEach { item ->
            val o = item as? JsonObject ?: return@forEach
            log("UNIT id=${o["id"]} name=${(o["name"] as? JsonPrimitive)?.content}")
        }
        (items.firstOrNull() as? JsonObject)?.let { log("LIST_ITEM_KEYS ${it.keys}") }
    }

    private fun probeUnit(id: Int) {
        log("=== UNIT $id ===")
        runCatching { get("device/$id") }.onSuccess { (code, body) ->
            if (code != 200) { log("DEVICE_HTTP $code"); return@onSuccess }
            val data = (json.parseToJsonElement(body) as? JsonObject)?.get("data") as? JsonObject
            log("DEVICE_NAME ${(data?.get("name") as? JsonPrimitive)?.content}")
            log("DEVICE_KEYS ${data?.keys}")
            (data?.get("sensors") as? JsonArray)?.forEach { s ->
                val o = s as? JsonObject ?: return@forEach
                log("SENSOR name=${(o["name"] as? JsonPrimitive)?.content} type=${(o["type"] as? JsonPrimitive)?.content}")
            }
        }.onFailure { log("DEVICE_ERROR ${it.message}") }

        runCatching { get("commands?connection=gprs&device_id=$id") }.onSuccess { (code, body) ->
            log("COMMANDS_HTTP $code")
            val pretty = runCatching { json.encodeToString(JsonElement.serializer(), json.parseToJsonElement(body)) }.getOrDefault(body)
            pretty.chunked(LOG_CHUNK).forEachIndexed { i, chunk -> log("COMMANDS_RAW[$i] $chunk") }
        }.onFailure { log("COMMANDS_ERROR ${it.message}") }
    }

    private fun log(message: String) { Log.i(TAG, message) }
}
