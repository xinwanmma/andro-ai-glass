package com.example.glassdemo.nsms

import com.antgroup.glasses.nearsome.nsms.BizEvent

/** 一条可发送的动作；data 是业务 PB 的十六进制文本，不含 NSMS 传输层封装。 */
data class CommandAction(
    val bizCode: Int,
    val description: String,
    val data: String,
) {
    override fun toString(): String = description
}

/** 集中管理动作配置，描述只用于展示，不参与发送通道判断。 */
internal object CommandActions {
    private val touchpadActions = listOf(
        CommandAction(BizEvent.BIZ_CODE_TOUCHPAD, "左", "08 02 32 02 08 03"),
        CommandAction(BizEvent.BIZ_CODE_TOUCHPAD, "右", "08 02 32 02 08 04"),
        CommandAction(BizEvent.BIZ_CODE_TOUCHPAD, "单击", "08 01 32 02 08 01"),
        CommandAction(BizEvent.BIZ_CODE_TOUCHPAD, "双击", "08 01 32 02 08 02"),
    )

    private val recordingActions = listOf(
        CommandAction(BizEvent.BIZ_CODE_DEVICE_CONTROL, "打开录音", "08 07 32 02 32 00"),
        CommandAction(BizEvent.BIZ_CODE_DEVICE_CONTROL, "关闭录音", "08 08 32 02 32 00"),
    )
    private val photoActions = listOf(
        // action=9，mode=0 拍照并返回图片；640×480，quality=50。
        CommandAction(BizEvent.BIZ_CODE_DEVICE_CONTROL, "拍照", "08 09 32 0A 6A 08 08 80 05 10 E0 03 18 32"),
    )
    val applicationActions = recordingActions + photoActions
    private val standardActions = touchpadActions + applicationActions

    fun commands(): List<CommandAction> = touchpadActions

    fun forMode(mode: DemoLinkMode): List<CommandAction> =
        if (mode == DemoLinkMode.STANDARD) standardActions else touchpadActions
}
