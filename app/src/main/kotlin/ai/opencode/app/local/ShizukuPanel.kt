package ai.opencode.app.local

import ai.opencode.feature.settings.*
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import rikka.shizuku.Shizuku

@Composable
internal fun ShizukuPanel(bridge: LocalDeviceBridge) {
    val context = LocalContext.current
    var state by remember { mutableIntStateOf(-1) }
    var enabled by remember { mutableStateOf(bridge.allowShizuku) }
    var error by remember { mutableStateOf("") }
    LaunchedEffect(bridge) {
        while (true) {
            state = runCatching {
                when {
                    !Shizuku.pingBinder() -> 0
                    Shizuku.checkSelfPermission() != 0 -> 1
                    Shizuku.getUid() != 2000 -> 2
                    else -> 3
                }
            }.getOrDefault(0)
            enabled = bridge.allowShizuku
            delay(1000)
        }
    }
    Text("Acesso ao aparelho",modifier=Modifier.padding(16.dp))
    Text("Para conversar e usar arquivos do projeto, deixe os acessos desligados. Ative só o método que deseja usar para comandos no aparelho.",style=SettingsText.summary,modifier=Modifier.padding(horizontal=16.dp))
    SettingsRow(title="Shizuku · sem root",symbol=null)
    Text(when(state) {
        0 -> "Abra o Shizuku, inicie o serviço e volte aqui. Se já iniciou, confira se este app está visível no Shizuku."
        1 -> "Serviço iniciado. Autorize o OpenCode Local no Shizuku e depois libere o acesso no chat."
        2 -> "O Shizuku não está no modo ADB. Inicie por depuração sem fio ou configure root abaixo."
        3 -> "Conectado. Com acesso no chat, o agente poderá executar comandos Android e alterar dados."
        else -> "Verificando serviço…"
    },style=SettingsText.summary,modifier=Modifier.padding(16.dp))
    if (state in 0..2) SettingsButtonRow(title=if(state==1) "Pedir autorização" else "Abrir Shizuku",onClick={
        error=""
        runCatching {
            if(state==1) Shizuku.requestPermission(732)
            else context.startActivity(context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                ?: Intent(Intent.ACTION_VIEW,Uri.parse("https://shizuku.rikka.app/download/")))
        }.onFailure { error="Abra o Shizuku manualmente e confira os aplicativos autorizados." }
    })
    if(error.isNotEmpty()) Text(error,modifier=Modifier.padding(16.dp))
    SettingsToggleRow(title="Permitir Shizuku no chat",checked=enabled,enabled=enabled || state==3,onCheckedChange={
        if(!it || ShizukuLink.ready()) { bridge.allowShizuku=it; enabled=it }
    })
}

@Composable
internal fun DevicePowerStatus() {
    val context = LocalContext.current
    var reading by remember { mutableStateOf("") }
    LaunchedEffect(context) {
        while (true) {
            val battery = context.registerReceiver(null,android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (battery != null) {
                val level = battery.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL,-1)
                val scale = battery.getIntExtra(android.os.BatteryManager.EXTRA_SCALE,0)
                val temp = battery.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE,Int.MIN_VALUE)
                reading = listOfNotNull(
                    if(level>=0 && scale>0) "Bateria ${level*100/scale}%" else null,
                    if(temp != Int.MIN_VALUE) "Temperatura da bateria ${temp/10.0} °C" else null
                ).joinToString("  ·  ")
            }
            delay(15000)
        }
    }
    if (reading.isNotEmpty()) Text(reading,style=SettingsText.summary,modifier=Modifier.padding(16.dp))
}
