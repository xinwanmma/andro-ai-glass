package com.example.glassdemo

import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import com.antgroup.glasses.nearsome.utils.DeviceInfoUtil
import com.antgroup.glasses.nearsome.utils.Logger
import com.antgroup.glasses.nearsome.utils.PermissionsUtil
import com.example.glassdemo.nsms.NSMSController

/** C 方案入口：单页调试控制台，连接、指令、应用、日志由 View 切换。 */
class MainActivity : AppCompatActivity() {
    companion object {
        private const val TAG = "MainActivity"
        private const val REQUEST_CODE_PERMISSIONS = 100
        private const val STATE_TAB = "console_tab"
        private val REQUIRED_PERMISSIONS = PermissionsUtil.needPermissions()
    }

    private lateinit var nsmsController: NSMSController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        Logger.d(TAG, "品牌：${DeviceInfoUtil.getBrand()}，产品：${DeviceInfoUtil.getProduct()}，类型：${DeviceInfoUtil.getHardwareModel()}")

        NSConsole.init(findViewById(R.id.bluetooth_log_text_view), findViewById<ScrollView>(R.id.bluetooth_log_scroll_view))
        nsmsController = NSMSController(this)
        nsmsController.setupBluetoothModule(findViewById(R.id.main), savedInstanceState?.getString(STATE_TAB))
        // 授权只提供使用前提，不会自动开启 NSMS 服务。
        val missing = REQUIRED_PERMISSIONS.filter { ActivityCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) ActivityCompat.requestPermissions(this, missing.toTypedArray(), REQUEST_CODE_PERMISSIONS)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_TAB, nsmsController.selectedTab)
        super.onSaveInstanceState(outState)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_CODE_PERMISSIONS && (grantResults.isEmpty() || grantResults.any { it != PackageManager.PERMISSION_GRANTED })) {
            Toast.makeText(this, "权限被拒绝，蓝牙功能不可用", Toast.LENGTH_SHORT).show()
            NSConsole.appendLog("权限被拒绝，请在系统设置中允许蓝牙相关权限后重试")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!nsmsController.showConnectionTab()) super.onBackPressed()
    }

    override fun onDestroy() {
        if (::nsmsController.isInitialized) nsmsController.closeBluetoothModule()
        super.onDestroy()
    }
}
