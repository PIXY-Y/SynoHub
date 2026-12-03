package com.synohub.feature.files

import androidx.compose.runtime.*
import com.synohub.core.dsm.bi
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** The NAS package resolves DSM paths with this account's File Station session.
 * They are not Local driver mount paths: never prepend /NAS or guess a volume. */
internal fun dsmUploadSelection(flow: DriveTransfer, paths: List<String>): DriveTransfer {
    val groups = filesCloudBatches(paths, emptyList(), fileStationSource = true)
    return flow.copy(batch = groups.first(), otherBatches = groups.drop(1))
}

internal fun dsmUploadAction(action: String) = if (action == "copy") "copy_from_dsm" else action

@Composable
internal fun CloudNasUploadDialog(flow: DriveTransfer, owner: String, repo: FileStationRepository,
    clouds: List<DriveRoot>, call: suspend (String, JsonObject) -> JsonElement,
    close: () -> Unit, submitted: (Int) -> Unit) = key(flow, owner) {
    var picked by remember { mutableStateOf<DriveTransfer?>(null) }
    val ready = picked
    if (ready == null) {
        CloudNasPicker(repo, foldersOnly = false, initial = "", onPick = { _, _ -> }, onClose = close,
            titleText = bi("选择 NAS 文件或文件夹","Choose NAS files or folders"),
            onPickMany = { paths -> picked = dsmUploadSelection(flow, paths) })
    } else {
        DriveTransferPicker(ready, owner, emptyList(), clouds, { action, body -> call(dsmUploadAction(action), body) },
            close, submitted)
    }
}
