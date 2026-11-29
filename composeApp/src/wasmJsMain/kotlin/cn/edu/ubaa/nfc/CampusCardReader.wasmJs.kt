package cn.edu.ubaa.nfc

import androidx.compose.runtime.Composable

/** 非 Android 平台：没有可用的 NFC 读卡通道（iOS 仅开放 NDEF），直接上报不支持。 */
@Composable
actual fun rememberCampusCardReader(onStatus: (NfcStatus) -> Unit): CampusCardReader =
    rememberUnsupportedReader(onStatus)
