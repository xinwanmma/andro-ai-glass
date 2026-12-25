package com.example.glassdemo.nsms.standard

import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import com.example.glassdemo.R
import com.example.glassdemo.nsms.CommandAction
import com.example.glassdemo.nsms.CommandActions
import com.example.glassdemo.nsms.NSMSModel

/** Standard 应用分区：输入保留在视图内，发送操作交给协调器。 */
internal class StandardApplicationsView(root: View) {
    private val packageInput = root.findViewById<EditText>(R.id.application_package_input)
    private val textInput = root.findViewById<EditText>(R.id.application_text_input)
    private val hint = root.findViewById<TextView>(R.id.application_connection_hint)
    private val open = root.findViewById<Button>(R.id.application_open)
    private val send = root.findViewById<Button>(R.id.application_send_text)
    private val actionButtons = listOf(R.id.application_record_start, R.id.application_record_stop, R.id.application_photo)
        .map { root.findViewById<Button>(it) }

    init {
        root.findViewById<View>(R.id.application_clear_package).setOnClickListener { packageInput.text.clear() }
    }

    fun bind(onOpen: (String) -> Unit, onSend: (String, String) -> Unit, onAction: (CommandAction, String) -> Unit) {
        open.setOnClickListener { onOpen(packageInput.text.toString()) }
        send.setOnClickListener { onSend(packageInput.text.toString(), textInput.text.toString()) }
        actionButtons.zip(CommandActions.applicationActions).forEach { (button, action) ->
            button.setOnClickListener { onAction(action, action.data) }
        }
    }

    fun render(model: NSMSModel) {
        (actionButtons + open + send).forEach {
            it.isEnabled = model.canSend
            it.alpha = if (model.canSend) 1f else 0.4f
        }
        hint.text = if (model.canSend) "NSMS 已连接 · 可打开应用和发送文案" else "请先开启服务并完成 NSMS 连接；可先编辑内容。"
    }
}
