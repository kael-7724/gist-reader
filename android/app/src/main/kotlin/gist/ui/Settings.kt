package gist.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import gist.core.AI
import gist.core.Api
import gist.core.ApiError
import gist.core.Ask
import gist.core.Credentials
import gist.core.Empty
import gist.core.Friend
import gist.core.Provider
import gist.core.SharedKey
import gist.core.Store
import kkpcenluv.gist.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

private enum class Page(val title: String) { home("设置"), ai("AI 模型"), maimemo("墨墨背单词"), password("修改密码"), admin("账号管理") }
private val looks = listOf("跟随系统" to { Icons.auto }, "白天" to { Icons.sun }, "黑夜" to { Icons.moon })

@Composable
fun SettingsSheet(store: Store) {
    var page by remember { mutableStateOf(Page.home) }; val room = LocalRoom.current
    BackHandler(page != Page.home) { page = Page.home }
    AnimatedContent(page, transitionSpec = { val d = if (targetState == Page.home) -1 else 1; (slideInHorizontally(tween(260)) { it / 5 * d } + fadeIn(tween(220))) togetherWith (slideOutHorizontally(tween(220)) { -it / 6 * d } + fadeOut(tween(140))) }, label = "settings") { now ->
        SheetPage(now.title, { if (now != Page.home) Capsule { IconButton(Icons.back, "返回") { page = Page.home } } }) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 18.dp, end = 18.dp, top = room.top + 76.dp, bottom = room.bottom + 24.dp), Arrangement.spacedBy(24.dp)) {
                when (now) { Page.home -> Home(store) { page = it }; Page.ai -> AISettings(store); Page.maimemo -> Maimemo(store); Page.password -> Password(store) { page = Page.home }; Page.admin -> Admin(store) }
            }
        }
    }
}

// Rows and groups

@Composable private fun Group(title: String = "", note: String = "", error: Boolean = false, content: @Composable ColumnScope.() -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    if (title.isNotEmpty()) Txt(title, Modifier.padding(start = 16.dp), 13f, Ink.soft)
    Column(Modifier.fillMaxWidth().background(Ink.tile, RoundedCornerShape(20.dp)).padding(horizontal = 16.dp), content = content)
    if (note.isNotEmpty()) Txt(note, Modifier.padding(horizontal = 16.dp), 13f, if (error) Ink.alarm else Ink.soft, leading = 1.5f)
}
@Composable private fun Rule() = Box(Modifier.fillMaxWidth().height(0.7.dp).background(Ink.line))
@Composable private fun Row_(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) = Row(modifier.fillMaxWidth().defaultMinSize(minHeight = 54.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically, content)
@Composable private fun Line(name: String, icon: ImageVector? = null, value: String = "", color: Color = Ink.text, arrow: Boolean = false, enabled: Boolean = true, busy: Boolean = false, act: () -> Unit) = Row_(Modifier.alpha(if (enabled || busy) 1f else 0.4f).press(enabled && !busy, scale = 0.985f, onClick = act)) {
    if (icon != null) Glyph(icon, 20.dp, color); Txt(name, Modifier.weight(1f), 16f, color); if (value.isNotEmpty()) Txt(value, size = 15f, color = Ink.soft, lines = 1); if (busy) Spinner(Ink.soft) else if (arrow) Glyph(Icons.chevron, 17.dp, Ink.soft)
}
private val raw = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password)
@Composable private fun RowScope.Input(value: String, hint: String, secret: Boolean = true, change: (String) -> Unit) = Field(value, change, hint, Modifier.weight(1f), if (secret) raw else KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri), hidden = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None, bare = true, minHeight = 54.dp)

@Composable
private fun Home(store: Store, go: (Page) -> Unit) {
    Group {
        Line("AI 模型", Icons.sparkles, if (store.ai.connected) if (store.ai.shared) "共享 Key" else store.ai.model.orEmpty() else "未连接", arrow = true) { go(Page.ai) }; Rule()
        Line("墨墨背单词", Icons.upload, if (store.maimemo) "已连接" else "未连接", arrow = true) { go(Page.maimemo) }
    }
    LookPicker(store)
    Group(store.account?.username.orEmpty()) {
        if (store.account?.isAdmin == true) { Line("账号管理", Icons.users, arrow = true) { go(Page.admin) }; Rule() }
        if (store.account?.fixedPassword != true) { Line("修改密码", Icons.key, arrow = true) { go(Page.password) }; Rule() }
        Line("退出登录", Icons.logout) { store.ask = Ask("退出登录？", button = "退出", danger = true) { store.signOut() } }
    }
    Txt("Gist ${BuildConfig.VERSION_NAME}", Modifier.fillMaxWidth(), 13f, Ink.soft, align = androidx.compose.ui.text.style.TextAlign.Center)
}
/** 跟随系统、白天、黑夜. The new look spreads out from the finger. */
@Composable
fun LookPicker(store: Store) {
    val view = LocalView.current; val system = androidx.compose.foundation.isSystemInDarkTheme()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        looks.forEachIndexed { i, (name, icon) ->
            val on = store.settings.look == i
            Row(Modifier.weight(1f).height(48.dp).press { if (!on) { Haptic.tap(); val dark = when (i) { 1 -> false; 2 -> true; else -> system }; if (dark == Ink.dark) store.settings.look = i else Reveal.change(view) { store.settings.look = i } } }.background(if (on) Ink.text else Ink.tile, RoundedCornerShape(14.dp)).semantics { contentDescription = name; selected = on }, Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                Glyph(icon(), 17.dp, if (on) Ink.paper else Ink.text); Txt(name, size = 14f, weight = 500, color = if (on) Ink.paper else Ink.text, lines = 1)
            }
        }
    }
}

@Composable
fun StyleSheet(store: Store) {
    val s = store.settings
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 22.dp, end = 22.dp, top = 36.dp, bottom = LocalRoom.current.bottom + 14.dp), Arrangement.spacedBy(18.dp)) {
        LookPicker(store)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Dial("字号", s.size, 15f..34f, 18, "${s.size.roundToInt()}") { s.size = it.roundToInt().toFloat() }
            Dial("行距", s.leading, 1.3f..2.4f, 21, "%.2f".format(s.leading)) { s.leading = (it * 20).roundToInt() / 20f }
            Dial("字距", s.spacing, 0f..2f, 19, "%.1f".format(s.spacing)) { s.spacing = (it * 10).roundToInt() / 10f }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Face.names.forEachIndexed { i, name -> Column(Modifier.weight(1f).height(66.dp).press { Haptic.tap(); s.face = i }.border(1.dp, if (s.face == i) Ink.text else Ink.line, RoundedCornerShape(14.dp)).semantics { contentDescription = name; selected = s.face == i }, Arrangement.spacedBy(3.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) { Txt("Ag", size = 22f, font = Face.reading(i, 22f), leading = 1.1f); Txt(name, size = 11f, color = Ink.soft, lines = 1) } }
        }
        Column {
            Row_ { Txt("考研词标记", Modifier.weight(1f)); Toggle(s.exam, "考研词标记") { s.exam = it } }
            Row_ { Txt("全文对照翻译", Modifier.weight(1f)); Toggle(s.bilingual, "全文对照翻译") { store.toggleBilingual() } }
        }
    }
}

@Serializable private class Connect(val endpoint: String, val model: String, val apiKey: String, val thinkingMode: String)
@Serializable private class ListModels(val endpoint: String, val apiKey: String)
@Serializable private class Models(val models: List<String> = emptyList())

@Composable
private fun AISettings(store: Store) {
    val now = store.ai; val scope = rememberCoroutineScope(); val context = LocalContext.current; val keyboard = LocalSoftwareKeyboardController.current
    var provider by remember { mutableStateOf(now.endpoint?.let(Provider::of) ?: Provider.all[0]) }; var endpoint by remember { mutableStateOf(if (provider.id == "custom") now.endpoint.orEmpty() else "") }; var model by remember { mutableStateOf(now.model ?: provider.models.firstOrNull().orEmpty()) }
    var key by remember { mutableStateOf("") }; var thinking by remember { mutableStateOf(now.thinkingMode == "enabled") }; var models by remember { mutableStateOf(emptyList<String>()) }; var busy by remember { mutableStateOf(false) }; var listing by remember { mutableStateOf(false) }; var message by remember { mutableStateOf("") }
    var choosing by remember { mutableStateOf(false) }; var modelling by remember { mutableStateOf(false) }
    val address = if (provider.id == "custom") endpoint.trim() else provider.endpoint; val needsKey = !now.connected || now.shared || address != now.endpoint
    val attempt = { flag: (Boolean) -> Unit, work: suspend () -> Unit -> keyboard?.hide(); flag(true); message = ""; scope.launch { try { work() } catch (e: ApiError) { message = e.message } finally { flag(false) } } }
    Group(note = if (now.shared) "现在用的是管理员共享的 Key，可以直接翻译。填自己的 Key 之后就用自己的额度。" else "") {
        Row_(Modifier.press(scale = 0.985f) { choosing = true }) { Txt("服务商", Modifier.weight(1f), 16f); Txt(provider.name, size = 15f, color = Ink.soft); Box { Glyph(Icons.updown, 16.dp, Ink.soft); Menu(choosing, { choosing = false }, Provider.all.map { Option(it.name, if (it.id == provider.id) Icons.check else Icons.sparkles) { provider = it; models = emptyList(); model = if (it.endpoint == now.endpoint) now.model.orEmpty() else it.models.firstOrNull().orEmpty() } }) } }
        if (provider.id == "custom") { Rule(); Row_ { Input(endpoint, "https://…/v1/chat/completions", false) { endpoint = it } } }
        Rule(); Row_ { Input(model, "模型名称", false) { model = it }; if (listing) Spinner(Ink.soft) else Box { IconButton(Icons.updown, "选择模型", size = 36.dp, glyph = 16.dp, color = Ink.soft) { modelling = true }; Menu(modelling, { modelling = false }, (provider.models + models).distinct().map { Option(it, if (it == model) Icons.check else Icons.sparkles) { model = it } } + Option("获取完整列表", Icons.down) { attempt({ listing = it }) { models = store.api.send<_, Models>("POST", "/api/ai/models", ListModels(address, key)).models; store.say("找到 ${models.size} 个模型") } }) } }
        if (provider.thinking) { Rule(); Row_ { Txt("联想时深度思考", Modifier.weight(1f), 16f); Toggle(thinking, "联想时深度思考") { thinking = it } } }
    }
    Group(note = message, error = true) { Row_ { Input(key, if (needsKey) "粘贴 API Key" else "留空则不变") { key = it } }; if (needsKey && provider.keyURL.isNotEmpty()) { Rule(); Line("获取 ${provider.name} API Key", Icons.link) { context.open(provider.keyURL) } } }
    Group {
        Line(if (busy) "正在测试连接" else "保存", enabled = address.isNotEmpty() && model.isNotEmpty() && (!needsKey || key.isNotEmpty()), busy = busy) { attempt({ busy = it }) { store.ai = store.api.send("POST", "/api/ai/connection", Connect(address, model.trim(), key.trim(), if (provider.thinking && thinking) "enabled" else "disabled")); key = ""; Haptic.done(); store.say("${if (provider.id == "custom") "模型" else provider.name} 已连接", "check") } }
        if (now.connected && !now.shared) { Rule(); Line("断开", color = Ink.alarm) { attempt({ busy = it }) { store.api.request("DELETE", "/api/ai/connection"); store.ai = store.api.get<AI>("/api/ai/connection"); store.say(if (store.ai.shared) "已改用共享 Key" else "已断开") } } }
    }
}

@Composable
private fun Maimemo(store: Store) {
    val scope = rememberCoroutineScope(); val context = LocalContext.current; var token by remember { mutableStateOf("") }; var busy by remember { mutableStateOf(false) }; var message by remember { mutableStateOf("") }
    val attempt = { work: suspend () -> Unit -> busy = true; message = ""; scope.launch { try { work() } catch (e: ApiError) { message = e.message } finally { busy = false } } }
    if (store.maimemo) Group(note = message.ifEmpty { "在单词本里一键同步，单词带着释义过去。" }, error = message.isNotEmpty()) { Row_ { Glyph(Icons.synced); Txt("已连接", size = 16f) }; Rule(); Line("断开", color = Ink.alarm, busy = busy) { store.ask = Ask("断开墨墨？", "已经同步的单词不受影响", "断开", true) { attempt { store.api.request("DELETE", "/api/maimemo/connection"); store.maimemo = false } } } }
    else {
        Group(note = message, error = true) { Row_ { Input(token, "粘贴凭证") { token = it } }; Rule(); Line("获取凭证", Icons.link) { context.open("https://open.maimemo.com/open/api/v1/tokens/openapi") } }
        Group { Line("连接", enabled = token.isNotEmpty(), busy = busy) { attempt { store.api.send<_, Empty>("POST", "/api/maimemo/connection", mapOf("token" to token.trim())); token = ""; store.maimemo = true; store.say("墨墨已连接", "check") } } }
    }
}

@Composable
private fun Password(store: Store, done: () -> Unit) {
    val scope = rememberCoroutineScope(); var current by remember { mutableStateOf("") }; var next by remember { mutableStateOf("") }; var again by remember { mutableStateOf("") }; var busy by remember { mutableStateOf(false) }; var message by remember { mutableStateOf("") }
    Group(note = message, error = true) { Row_ { Input(current, "当前密码") { current = it } }; Rule(); Row_ { Input(next, "新密码，至少 8 位") { next = it } }; Rule(); Row_ { Input(again, "再输一次") { again = it } } }
    Group(note = "改完之后，其他设备需要重新登录。") { Line("保存", enabled = current.isNotEmpty() && next.length >= 8 && again.isNotEmpty(), busy = busy) {
        if (next != again) { message = "两次输入的新密码不一样"; return@Line }
        busy = true; message = ""; scope.launch { try {
            val account = store.account; val name = account?.login ?: account?.username.orEmpty()
            val body = if (account?.shared == true) withContext(Dispatchers.Default) { mapOf("currentKey" to Api.derive(name, current), "nextKey" to Api.derive(name, next)) } else mapOf("current" to current, "next" to next)
            store.api.send<_, Empty>("POST", "/account/password", body); store.say(if (account?.shared == true) "密码已修改，手迹也用新密码" else "密码已修改", "check"); done()
        } catch (e: ApiError) { message = e.message }; busy = false }
    } }
}

@Serializable private class Order(val action: String, val username: String? = null)
@Serializable private class Friends(val users: List<Friend> = emptyList())
@Composable
private fun Admin(store: Store) {
    val scope = rememberCoroutineScope(); val context = LocalContext.current; val keyboard = LocalSoftwareKeyboardController.current
    var friends by remember { mutableStateOf<List<Friend>?>(null) }; var shared by remember { mutableStateOf(SharedKey()) }; var name by remember { mutableStateOf("") }; var key by remember { mutableStateOf("") }; var message by remember { mutableStateOf("") }; var keyMessage by remember { mutableStateOf("") }; var busy by remember { mutableStateOf(false) }; var ticket by remember { mutableStateOf<Pair<String, String>?>(null) }; var menu by remember { mutableStateOf<String?>(null) }
    suspend fun load() { friends = store.api.send<_, Friends>("POST", "/admin/api", Order("list")).users; shared = store.api.get("/api/ai/shared") }
    LaunchedEffect(Unit) { try { load() } catch (e: ApiError) { message = e.message } }
    val order = { action: String, username: String, title: String? -> keyboard?.hide(); busy = true; message = ""; scope.launch {
        try {
            if (title != null) {
                val made: Credentials = store.api.send("POST", "/admin/api", Order(action, username)); val site = store.api.base
                ticket = title to "Gist 英语精读\n网址：$site\n用户名：${made.username}\n密码：${made.password}${if (action == "create") "（第一次在网页登录会让你换一个）" else ""}\n\n（可选）让 ChatGPT 每天自动导入文章用的连接地址，不要公开：\n$site/connector/${made.importToken}/mcp"; name = ""
            } else store.api.request("POST", "/admin/api", gist.core.json.encodeToString(Order(action, username)))
            load()
        } catch (e: ApiError) { message = e.message }; busy = false
    } }
    ticket?.let { (title, text) -> Group(title, "密码只显示这一次") { SelectionContainer { Txt(text, Modifier.padding(vertical = 14.dp), 14f, leading = 1.55f) }; Rule(); Line("发给对方", Icons.share) { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null)) }; Rule(); Line("复制", Icons.copy) { context.copy(text); store.say("已复制") } } }
    Group("新建账号", message.ifEmpty { "小写字母、数字、- 和 _，2–32 位。初始密码和用户名相同。" }, message.isNotEmpty()) { Row_ { Input(name, "用户名", false) { name = it }; TextButton("创建", !busy && name.trim().length >= 2) { order("create", name.trim().lowercase(), "账号已创建") } } }
    Group("朋友") {
        val list = friends
        if (list == null) Row_ { Shimmer(Modifier.weight(0.4f)); Box(Modifier.weight(0.6f)) } else if (list.isEmpty()) Row_ { Txt("还没有朋友的账号", size = 16f, color = Ink.soft) }
        list?.forEachIndexed { i, friend -> if (i > 0) Rule(); Row_ { Column(Modifier.weight(1f).padding(vertical = 9.dp)) { Serif(friend.username, 18f, 600); Txt(friend.createdAt.take(10), size = 12f, color = Ink.soft) }
            Box { IconButton(Icons.more, "管理 ${friend.username}", color = Ink.soft) { menu = friend.username }; Menu(menu == friend.username, { menu = null }, listOf(Option("重置密码", Icons.key) { store.ask = Ask("重置 ${friend.username} 的密码？", "旧密码和已登录的设备会立即失效", "重置") { order("reset", friend.username, "密码已重置") } }, Option("删除账号", Icons.trash, danger = true) { store.ask = Ask("删除 ${friend.username}？", "他的文章和单词会一起永久删除，无法恢复", "删除", true) { order("delete", friend.username, null) } })) } } }
    }
    Group("共享 DeepSeek Key", keyMessage.ifEmpty { "没填自己 Key 的账号都用这个，费用从它的余额里扣。" }, keyMessage.isNotEmpty()) {
        Row_ { Input(key, if (shared.configured) "sk-…${shared.last4.orEmpty()}" else "粘贴 API Key") { key = it }; TextButton("保存", !busy && key.isNotEmpty()) { busy = true; keyMessage = ""; scope.launch { try { shared = store.api.send("PUT", "/api/ai/shared", mapOf("apiKey" to key.trim())); key = ""; store.say("已保存", "check") } catch (e: ApiError) { keyMessage = e.message }; busy = false } } }
        if (shared.configured) { Rule(); Line("移除", color = Ink.alarm) { store.ask = Ask("移除共享 Key？", "没有自己 Key 的账号将不能翻译", "移除", true) { scope.launch { try { shared = store.api.read(store.api.request("DELETE", "/api/ai/shared")) } catch (e: ApiError) { keyMessage = e.message } } } } }
    }
}
