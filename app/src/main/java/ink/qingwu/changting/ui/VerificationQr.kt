package ink.qingwu.changting.ui

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import java.util.Base64

internal fun qrBitmap(encoded: String): Bitmap {
    val data = Base64.getDecoder().decode(encoded).toString(Charsets.ISO_8859_1)
    val matrix = QRCodeWriter().encode(data, BarcodeFormat.QR_CODE, 640, 640)
    val pixels = IntArray(640 * 640) { if (matrix[it % 640, it / 640]) android.graphics.Color.BLACK else android.graphics.Color.WHITE }
    return Bitmap.createBitmap(pixels, 640, 640, Bitmap.Config.ARGB_8888)
}

@Composable
internal fun VerificationQr(encoded: String) {
    val bitmap = remember(encoded) { qrBitmap(encoded).asImageBitmap() }
    Image(bitmap, "身份验证二维码", Modifier.fillMaxWidth().heightIn(max = 260.dp).aspectRatio(1f))
}

@Composable
internal fun ScanVerification(onCode: (String) -> Unit) {
    val scan = rememberLauncherForActivityResult(ScanContract()) { result ->
        val text = result.contents ?: return@rememberLauncherForActivityResult
        val bytes = result.originalIntent?.getByteArrayExtra("SCAN_RESULT_BYTE_SEGMENTS_0")
            ?: text.toByteArray(Charsets.ISO_8859_1)
        onCode(Base64.getEncoder().withoutPadding().encodeToString(bytes))
    }
    AppTextButton({
        scan.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            .addExtra("CHARACTER_SET", "ISO-8859-1").setBeepEnabled(false)
            .setOrientationLocked(false).setPrompt("扫描对方设备上的验证二维码"))
    }) { Text("扫一扫") }
}
