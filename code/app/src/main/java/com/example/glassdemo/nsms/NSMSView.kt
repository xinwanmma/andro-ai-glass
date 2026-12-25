package com.example.glassdemo.nsms

import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import com.example.glassdemo.NSConsole
import com.example.glassdemo.R
import com.example.glassdemo.nsms.lite.LiteView
import com.example.glassdemo.nsms.plus.PlusView
import com.example.glassdemo.nsms.standard.StandardController
import com.example.glassdemo.nsms.standard.StandardView
import com.example.glassdemo.nsms.standard.StandardApplicationsView

/** C 方案公共视图：固定连接链路与操作分区，模式内部控件仍由各自 View 管理。 */
class NSMSView(private val root: View) {
    private enum class Tab(val buttonId: Int, val panelId: Int) {
        CONNECTION(R.id.tab_connection, R.id.panel_connection),
        COMMANDS(R.id.tab_commands, R.id.panel_commands),
        APPLICATIONS(R.id.tab_applications, R.id.panel_applications),
        LOGS(R.id.tab_logs, R.id.panel_logs)
    }

    private val plus = PlusView(root)
    private val standard = StandardView(root)
    private val applications = StandardApplicationsView(root)
    private val lite = LiteView(root)
    private val plusTab = root.findViewById<TextView>(R.id.mode_plus)
    private val standardTab = root.findViewById<TextView>(R.id.mode_standard)
    private val liteTab = root.findViewById<TextView>(R.id.mode_simple)
    private val sendDirection = root.findViewById<Button>(R.id.btn_send_direction)
    private var currentTab = Tab.CONNECTION
    private var actionMode: DemoLinkMode? = null
    private var keyboardLayoutListener: android.view.ViewTreeObserver.OnGlobalLayoutListener? = null
    val selectedTab: String get() = currentTab.name

    fun bind(
        standardController: StandardController,
        onSendDirection: (CommandAction, String) -> Unit,
        onOpenApplication: (String) -> Unit,
        onSendApplicationText: (String, String) -> Unit,
        restoredTab: String? = null
    ) {
        val landscape = root.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        root.findViewById<View>(R.id.console_intro).visibility = if (landscape) View.GONE else View.VISIBLE
        root.findViewById<View>(R.id.bluetooth_status).visibility = if (landscape) View.GONE else View.VISIBLE
        // 当前 AppCompat 窗口会消费 IME Insets；按可见窗口高度判断，兼容 API 29。
        val visibleFrame = android.graphics.Rect()
        keyboardLayoutListener = android.view.ViewTreeObserver.OnGlobalLayoutListener {
            root.getWindowVisibleDisplayFrame(visibleFrame)
            val keyboardVisible = root.rootView.height - visibleFrame.bottom > root.rootView.height * 0.15f
            val compact = keyboardVisible ||
                root.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
            val visibility = if (compact) View.GONE else View.VISIBLE
            root.findViewById<View>(R.id.console_intro).visibility = visibility
            root.findViewById<View>(R.id.bluetooth_status).visibility = visibility
        }.also { root.viewTreeObserver.addOnGlobalLayoutListener(it) }
        standard.bind(standardController) { showTab(Tab.COMMANDS) }
        applications.bind(onOpenApplication, onSendApplicationText, onSendDirection)
        // 只展示固定模式；Plus/Lite 的服务按钮不绑定任何操作。
        listOf(plusTab, standardTab, liteTab).forEach {
            it.setOnClickListener(null)
            it.isClickable = false
            it.isFocusable = false
        }
        plusTab.visibility = View.GONE
        liteTab.visibility = View.GONE
        Tab.values().forEach { tab -> root.findViewById<View>(tab.buttonId).setOnClickListener { showTab(tab) } }
        root.findViewById<View>(R.id.console_open_logs).setOnClickListener { showTab(Tab.LOGS) }
        root.findViewById<Button>(R.id.bluetooth_clear_log).setOnClickListener { NSConsole.clearLog() }
        showTab(Tab.values().firstOrNull { it.name == restoredTab } ?: Tab.CONNECTION)

        val spinner = root.findViewById<Spinner>(R.id.direction_action_spinner)
        val input = root.findViewById<EditText>(R.id.direction_content_input)
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val action = spinner.getItemAtPosition(position) as? CommandAction ?: return
                input.setText(action.data)
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        sendDirection.setOnClickListener {
            val action = spinner.selectedItem as? CommandAction ?: return@setOnClickListener
            onSendDirection(action, input.text.toString())
        }
    }

    private fun showTab(tab: Tab) {
        if (currentTab != tab) {
            root.findFocus()?.clearFocus()
            (root.context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                .hideSoftInputFromWindow(root.windowToken, 0)
        }
        currentTab = tab
        Tab.values().forEach {
            root.findViewById<View>(it.panelId).visibility = if (it == tab) View.VISIBLE else View.GONE
            renderSelection(root.findViewById(it.buttonId), it == tab)
        }
    }

    /** 返回键优先回到连接分区；已经在连接分区时由 Activity 处理退出。 */
    fun showConnectionTab(): Boolean {
        if (currentTab == Tab.CONNECTION) return false
        showTab(Tab.CONNECTION)
        return true
    }

    fun showSendFeedback(message: String, isError: Boolean = false) {
        root.findViewById<EditText>(R.id.direction_content_input).error = if (isError) message else null
        android.widget.Toast.makeText(root.context, message, android.widget.Toast.LENGTH_SHORT).show()
    }

    fun dispose() {
        plus.dispose()
        keyboardLayoutListener?.let { root.viewTreeObserver.removeOnGlobalLayoutListener(it) }
        keyboardLayoutListener = null
    }

    fun render(model: NSMSModel) {
        if (actionMode != model.mode) {
            actionMode = model.mode
            val actions = CommandActions.commands()
            val adapter = ArrayAdapter(root.context, R.layout.item_direction_spinner, actions)
            adapter.setDropDownViewResource(R.layout.item_direction_spinner)
            root.findViewById<Spinner>(R.id.direction_action_spinner).adapter = adapter
            root.findViewById<EditText>(R.id.direction_content_input).setText(actions.first().data)
        }
        val isStandard = model.mode == DemoLinkMode.STANDARD
        root.findViewById<View>(R.id.tab_applications).visibility = if (isStandard) View.VISIBLE else View.GONE
        if (!isStandard && currentTab == Tab.APPLICATIONS) showTab(Tab.CONNECTION)
        applications.render(model)
        val isLite = model.mode == DemoLinkMode.LITE
        val isPlus = model.mode == DemoLinkMode.PLUS
        plus.render(model, model.mode == DemoLinkMode.PLUS)
        standard.render(model, model.mode == DemoLinkMode.STANDARD)
        lite.render(model, isLite)
        val musicVisibility = if (isPlus) View.VISIBLE else View.GONE
        root.findViewById<View>(R.id.music_controls_title).visibility = musicVisibility
        root.findViewById<View>(R.id.music_controls).visibility = musicVisibility
        renderSelection(plusTab, model.mode == DemoLinkMode.PLUS)
        renderSelection(standardTab, model.mode == DemoLinkMode.STANDARD)
        renderSelection(liteTab, isLite)
        sendDirection.isEnabled = model.canSend
        sendDirection.alpha = if (model.canSend) 1f else 0.4f
        val mode = model.mode.name.lowercase().replaceFirstChar { it.uppercase() }
        root.findViewById<TextView>(R.id.console_service_hint).text = if (model.serviceReady) "$mode 已开启 · 仅当前模式生效" else "默认关闭，需手动开启"
        val status = when {
            isPlus && model.isUnbinding -> "正在解绑设备…"
            isPlus && model.bindingDevice != null -> "正在绑定设备…"
            model.mode == DemoLinkMode.STANDARD && model.standardDisconnecting -> "正在断开连接…"
            model.isConnecting -> "正在建立 NSMS 连接…"
            model.canSend -> "NSMS 已连接 · 可以发送"
            !model.serviceReady -> "服务未开启"
            isLite && model.transportReady -> "三方已连接 · 等待 NSMS"
            else -> "服务已开启 · 等待连接"
        }
        root.findViewById<TextView>(R.id.console_footer_status).text = status
        root.findViewById<TextView>(R.id.bluetooth_status).text = "$mode · ${model.connectedDeviceName ?: status}"
        root.findViewById<TextView>(R.id.command_connection_hint).text = if (model.canSend) "${model.connectedDeviceName ?: model.connectedDeviceId} · NSMS 就绪" else if (isPlus) "需开启服务、绑定并连接设备；可先编辑指令。" else "需开启服务并完成 NSMS 连接；可先编辑指令。"
        renderNode(R.id.chain_service, "服务", model.serviceReady)
        renderNode(R.id.chain_transport, when (model.mode) {
            DemoLinkMode.PLUS -> "绑定"
            DemoLinkMode.STANDARD -> "设备"
            DemoLinkMode.LITE -> "三方"
        }, when (model.mode) {
            DemoLinkMode.PLUS -> model.hasBinding
            DemoLinkMode.STANDARD -> model.standardDevice != null
            DemoLinkMode.LITE -> model.transportReady
        }, isPlus && model.bindingDevice != null)
        renderNode(R.id.chain_nsms, if (isLite) "NSMS" else "连接", model.nsmsReady, model.isConnecting)
        renderNode(R.id.chain_send, "可发送", model.canSend)
    }

    private fun renderNode(id: Int, label: String, ready: Boolean, pending: Boolean = false) {
        root.findViewById<TextView>(id).apply {
            text = "$label\n${if (ready) "就绪" else if (pending) "连接中" else "待完成"}"
            renderSelection(this, ready)
        }
    }

    private fun renderSelection(text: TextView, selected: Boolean) {
        text.isSelected = selected
        text.setTextColor(root.context.getColor(if (selected) R.color.console_accent else R.color.console_muted))
    }
}
