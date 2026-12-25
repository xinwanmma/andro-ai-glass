package com.example.glassdemo.nsms

import com.antgroup.glasses.nearsome.constant.ErrorCode
import com.antgroup.glasses.nearsome.nsms.BizEvent
import com.antgroup.glasses.nearsome.nsms.pb.GpassBusinessMessage
import com.antgroup.glasses.nearsome.utils.HexUtil
import com.antgroup.glasses.nearsome.utils.Logger
import com.example.glassdemo.pb.devicecontrol.DeviceControlPayload
import com.example.glassdemo.pb.gpass_music.responsePB
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.protobuf.ProtoBuf

/** 业务回包解码与诊断日志；不持有页面或修改连接状态。 */
@OptIn(ExperimentalSerializationApi::class)
internal class NSMSDataHandler(private val onMusic: (responsePB) -> Unit) {
    // 保留原日志标签，便于继续检索已有日志及拼接照片分片。
    private companion object { const val TAG = "NSMSController" }

    fun onReceivedData(result: Int, bizcode: Int, data: ByteArray?) {
        try {
            when (bizcode) {
                BizEvent.BIZ_CODE_MUSIC -> data?.let { onMusic(ProtoBuf.decodeFromByteArray<responsePB>(it)) }
                BizEvent.BIZ_CODE_PHY_BTN_EVT -> Logger.i(
                    TAG,
                    "onReceivedData result=$result, bizcode=0x${bizcode.toString(16).uppercase()}, json=${data?.toString(Charsets.UTF_8)}",
                )
                BizEvent.BIZ_CODE_DEVICE_CONTROL -> handleDeviceControlData(result, data)
                else -> Logger.i(
                    TAG,
                    "onReceivedData result=$result, bizcode=0x${bizcode.toString(16).uppercase()}, data=${HexUtil.bytesToHex(data)}",
                )
            }
        } catch (e: Exception) {
            // 坏包不能中断主线程或影响后续设备回调。
            Logger.e(TAG, "业务回包解析失败：bizcode=0x${bizcode.toString(16).uppercase()}, size=${data?.size}", e)
        }
    }

    fun onAudioDataReceived(data: ByteArray?) {
        Logger.i(TAG, "onAudioDataReceived, data=${HexUtil.bytesToHex(data)}")
    }

    private fun handleDeviceControlData(result: Int, data: ByteArray?) {
        if (result != ErrorCode.SUCCESS.code || data == null || data.isEmpty()) {
            Logger.w(TAG, "设备控制回包无效：result=$result, size=${data?.size}")
            return
        }
        try {
            val message = GpassBusinessMessage.fromProtoBytes(data)
            val photo = DeviceControlPayload.photoFrom(message)
            if (photo == null) {
                Logger.i(TAG, "设备控制回包：isPhoto=false, action=${message.action}, code=${message.code}")
                return
            }
            val photoId = System.nanoTime().toString(16)
            // 只打印 PB 中的图片原始字节，不包含业务信封。
            val photoChunks = HexUtil.bytesToHex(photo.imageData).orEmpty().chunked(3000)
            Logger.i(
                TAG,
                "设备控制回包：isPhoto=true, id=$photoId, parts=${photoChunks.size}, format=${photo.format}, " +
                    "width=${photo.width}, height=${photo.height}, " +
                    "orientation=${photo.orientation}, timestampMs=${photo.timestampMs}, size=${photo.imageData.size}"
            )
            photoChunks.forEachIndexed { index, chunk ->
                Logger.i(TAG, "photoData id=$photoId part=${index + 1}/${photoChunks.size} data=$chunk")
            }
        } catch (e: Exception) {
            Logger.e(TAG, "设备控制 PB 解析失败，无法判断是否为照片", e)
        }
    }

}
