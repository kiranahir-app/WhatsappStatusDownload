package com.example.statussaver

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.storage.StorageManager
import android.provider.MediaStore
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.Button
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.bumptech.glide.Glide
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.OutputStream
import java.util.Locale
import kotlin.math.abs

data class StatusFile(
    val uri: Uri,
    val name: String,
    val lastModified: Long,
    val folderName: String = "Gallery",
    val durationMs: Long = 0L
)

class MainActivity : AppCompatActivity() {

    private lateinit var gridLayout: GridLayout
    private lateinit var tabImages: TextView
    private lateinit var tabVideos: TextView
    private lateinit var tabGallery: TextView
    private lateinit var tabSaved: TextView
    private lateinit var tabAudio: TextView
    private lateinit var btnTimeFilter: Button
    private lateinit var btnGrant: Button
    private lateinit var swipeRefreshLayout: SwipeRefreshLayout

    private var allFiles: List<StatusFile> = listOf()
    private var galleryVideos: List<StatusFile> = listOf()
    private var extractedAudioFiles: List<StatusFile> = listOf()
    private var selectedGalleryFolder: String? = null
    private var currentTab = "images"
    private var sortCriteria = "time_desc"
    private var selectedHourFilter = 0
    private var savedUri: Uri? = null

    private val galleryPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            loadGalleryVideos()
        } else {
            Toast.makeText(this, "Gallery permission denied; gallery videos cannot be listed.", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFF0F2F5.toInt())
        }

        val header = TextView(this).apply {
            text = "Save Status By Kiran"
            textSize = 20f
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(0xFF128C7E.toInt())
            setPadding(32, 32, 32, 32)
            gravity = Gravity.CENTER
        }
        rootLayout.addView(header)

        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(16, 16, 16, 8)
            gravity = Gravity.CENTER_VERTICAL
        }

        btnGrant = Button(this).apply {
            text = "Folder"
            textSize = 12f
            setBackgroundColor(0xFF25D366.toInt())
            setTextColor(0xFFFFFFFF.toInt())
            setOnClickListener { requestFolderPermission() }
        }

        val btnSort = Button(this).apply {
            text = "Sort ▾"
            textSize = 12f
            setOnClickListener { showSortDialog() }
        }

        btnTimeFilter = Button(this).apply {
            text = "Time: All ▾"
            textSize = 12f
            setOnClickListener { showTimeFilterDialog() }
        }

        val btnSettingsIcon = Button(this).apply {
            text = "⚙️"
            textSize = 14f
            setOnClickListener { showSettingsDialog() }
        }

        toolbar.addView(btnGrant, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(2, 0, 2, 0) })
        toolbar.addView(btnSort, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(2, 0, 2, 0) })
        toolbar.addView(btnTimeFilter, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(2, 0, 2, 0) })
        toolbar.addView(btnSettingsIcon, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(2, 0, 2, 0) })
        rootLayout.addView(toolbar)

        val tabsLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(0xFF128C7E.toInt())
        }

        tabImages = createTab("IMAGES", "images")
        tabVideos = createTab("VIDEOS", "videos")
        tabGallery = createTab("GALLERY", "gallery")
        tabSaved = createTab("SAVED", "saved")
        tabAudio = createTab("AUDIO", "audio")

        tabsLayout.addView(tabImages)
        tabsLayout.addView(tabVideos)
        tabsLayout.addView(tabGallery)
        tabsLayout.addView(tabSaved)
        tabsLayout.addView(tabAudio)
        rootLayout.addView(tabsLayout)

        swipeRefreshLayout = SwipeRefreshLayout(this).apply {
            setOnRefreshListener { refreshStatuses() }
        }

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT)
        }

        gridLayout = GridLayout(this).apply {
            columnCount = 1
            setPadding(16, 16, 16, 16)
        }
        scroll.addView(gridLayout)
        swipeRefreshLayout.addView(scroll)
        rootLayout.addView(swipeRefreshLayout, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT))

        setContentView(rootLayout)
        ensureGalleryPermissionAndLoad()
        loadExtractedAudioFiles()
        checkPersistedPermission()
    }

    private fun requiredGalleryVideoPermission(): String {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_VIDEO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
    }

    private fun ensureGalleryPermissionAndLoad() {
        val perm = requiredGalleryVideoPermission()
        if (ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED) {
            loadGalleryVideos()
        } else {
            galleryPermissionLauncher.launch(perm)
        }
    }

    private fun createTab(title: String, tabKey: String): TextView {
        return TextView(this).apply {
            text = title
            textSize = 9.5f
            gravity = Gravity.CENTER
            setTextColor(if (tabKey == "images") 0xFFFFFFFF.toInt() else 0xAAFFFFFF.toInt())
            setPadding(0, 24, 0, 24)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { switchTab(tabKey) }
        }
    }

    private fun updateTabBadges() {
        val currentTime = System.currentTimeMillis()
        val newImagesCount = allFiles.count { file ->
            val name = file.name.lowercase()
            (name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".png")) && (currentTime - file.lastModified <= 86400000L)
        }
        val newVideosCount = allFiles.count { file ->
            val name = file.name.lowercase()
            (name.endsWith(".mp4") || name.endsWith(".mkv") || name.endsWith(".avi")) && (currentTime - file.lastModified <= 86400000L)
        }

        tabImages.text = if (newImagesCount > 0) "IMAGES ($newImagesCount)" else "IMAGES"
        tabVideos.text = if (newVideosCount > 0) "VIDEOS ($newVideosCount)" else "VIDEOS"
    }

    private fun checkPersistedPermission() {
        val persistedUriPermissions = contentResolver.persistedUriPermissions
        for (permission in persistedUriPermissions) {
            if (permission.isReadPermission) {
                savedUri = permission.uri
                btnGrant.visibility = View.GONE
                loadStatuses(savedUri!!)
                break
            }
        }
        if (savedUri == null) {
            requestFolderPermission()
        }
    }

    private fun requestFolderPermission() {
        val sm = getSystemService(STORAGE_SERVICE) as StorageManager
        val intent = sm.primaryStorageVolume.createOpenDocumentTreeIntent()
        var uriString = intent.getParcelableExtra<Uri>("android.provider.extra.INITIAL_URI").toString()
        uriString = uriString.replace("/root/", "/document/")
        uriString += "%3AAndroid%2Fmedia%2Fcom.whatsapp%2FWhatsApp%2FMedia%2F.Statuses"
        intent.putExtra("android.provider.extra.INITIAL_URI", Uri.parse(uriString))
        folderPickerLauncher.launch(intent)
    }

    private val folderPickerLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val uri = result.data?.data
            if (uri != null) {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                savedUri = uri
                btnGrant.visibility = View.GONE
                loadStatuses(uri)
                Toast.makeText(this, "Folder Saved & Loaded!", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun loadGalleryVideos() {
        val perm = requiredGalleryVideoPermission()
        if (ContextCompat.checkSelfPermission(this, perm) != PackageManager.PERMISSION_GRANTED) {
            galleryPermissionLauncher.launch(perm)
            return
        }

        CoroutineScope(Dispatchers.IO).launch {
            val videos = mutableListOf<StatusFile>()
            val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            val projection = arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.DATE_ADDED,
                MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
                MediaStore.MediaColumns.RELATIVE_PATH
            )
            val sortOrder = "${MediaStore.MediaColumns.DATE_ADDED} DESC"

            contentResolver.query(collection, projection, null, null, sortOrder)?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
                val bucketCol = cursor.getColumnIndex(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
                val relPathCol = cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: "video.mp4"
                    val dateAddedSec = cursor.getLong(dateCol)
                    val bucketName = if (bucketCol >= 0) cursor.getString(bucketCol) else null
                    val relPath = if (relPathCol >= 0) cursor.getString(relPathCol) else null
                    val folderLabel = when {
                        !bucketName.isNullOrBlank() -> bucketName
                        !relPath.isNullOrBlank() -> relPath.trim('/').substringAfterLast('/', relPath.trim('/'))
                        else -> "Gallery Videos"
                    }
                    val contentUri = Uri.withAppendedPath(collection, id.toString())
                    videos.add(StatusFile(contentUri, name, dateAddedSec * 1000L, folderLabel))
                }
            }

            galleryVideos = videos
            withContext(Dispatchers.Main) {
                if (selectedGalleryFolder != null && galleryVideos.none { it.folderName == selectedGalleryFolder }) {
                    selectedGalleryFolder = null
                }
                if (currentTab == "gallery") {
                    renderGrid()
                }
            }
        }
    }

    private fun loadExtractedAudioFiles() {
        CoroutineScope(Dispatchers.IO).launch {
            val audioList = mutableListOf<StatusFile>()
            val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            val projection = arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.DATE_ADDED,
                MediaStore.Audio.AudioColumns.DURATION
            )
            val sortOrder = "${MediaStore.MediaColumns.DATE_ADDED} DESC"

            contentResolver.query(collection, projection, null, null, sortOrder)?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
                val durationCol = cursor.getColumnIndex(MediaStore.Audio.AudioColumns.DURATION)
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: "audio.mp3"
                    val dateAddedSec = cursor.getLong(dateCol)
                    val durationVal = if (durationCol >= 0) cursor.getLong(durationCol).coerceAtLeast(0L) else 0L
                    val lower = name.lowercase()
                    if (lower.endsWith(".mp3") || lower.endsWith(".m4a")) {
                        val contentUri = Uri.withAppendedPath(collection, id.toString())
                        audioList.add(StatusFile(contentUri, name, dateAddedSec * 1000L, "Music", durationVal))
                    }
                }
            }

            extractedAudioFiles = audioList
            withContext(Dispatchers.Main) {
                if (currentTab == "audio") {
                    renderGrid()
                }
            }
        }
    }

    private fun confirmAndDeleteAudio(fileObj: StatusFile) {
        AlertDialog.Builder(this)
            .setTitle("Delete Audio")
            .setMessage("Delete ${fileObj.name}?")
            .setPositiveButton("Delete") { _, _ ->
                deleteAudioFile(fileObj)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun deleteAudioFile(fileObj: StatusFile) {
        try {
            val deletedRows = contentResolver.delete(fileObj.uri, null, null)
            if (deletedRows > 0) {
                loadExtractedAudioFiles()
                Toast.makeText(this, "Deleted ${fileObj.name}", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Could not delete ${fileObj.name}", Toast.LENGTH_SHORT).show()
            }
        } catch (securityException: SecurityException) {
            Toast.makeText(this, "Cannot delete file created by another app.", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Delete failed: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun refreshStatuses() {
        loadGalleryVideos()
        loadExtractedAudioFiles()
        if (currentTab == "saved" || currentTab == "gallery" || currentTab == "audio") {
            renderGrid()
            swipeRefreshLayout.isRefreshing = false
            Toast.makeText(this, "Refreshed!", Toast.LENGTH_SHORT).show()
        } else if (savedUri != null) {
            loadStatuses(savedUri!!)
        } else {
            swipeRefreshLayout.isRefreshing = false
            Toast.makeText(this, "Please select WhatsApp folder first", Toast.LENGTH_SHORT).show()
        }
    }

    private fun loadStatuses(uri: Uri) {
        CoroutineScope(Dispatchers.IO).launch {
            val docFile = DocumentFile.fromTreeUri(this@MainActivity, uri)
            val cachedList = mutableListOf<StatusFile>()

            if (docFile != null && docFile.exists()) {
                for (file in docFile.listFiles()) {
                    val name = file.name ?: ""
                    if (name != ".nomedia") {
                        cachedList.add(StatusFile(file.uri, name, file.lastModified(), "WhatsApp Status"))
                    }
                }
                allFiles = cachedList

                val prefs = getSharedPreferences("StatusSaverPrefs", Context.MODE_PRIVATE)
                if (prefs.getBoolean("auto_save_enabled", false)) {
                    autoSaveNewStatuses()
                }
            }
            withContext(Dispatchers.Main) {
                updateTabBadges()
                renderGrid()
                swipeRefreshLayout.isRefreshing = false
            }
        }
    }

    private fun autoSaveNewStatuses() {
        for (fileObj in allFiles) {
            try {
                val inputStream = contentResolver.openInputStream(fileObj.uri) ?: continue
                val name = fileObj.name
                val mimeType = if (name.endsWith(".mp4")) "video/mp4" else "image/jpeg"
                val folderDir = if (name.endsWith(".mp4")) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES

                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, folderDir)
                }
                val collection = if (name.endsWith(".mp4")) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                val targetUri = contentResolver.insert(collection, values)
                if (targetUri != null) {
                    val out = contentResolver.openOutputStream(targetUri)
                    if (out != null) {
                        inputStream.copyTo(out)
                        out.close()
                    }
                }
                inputStream.close()
            } catch (e: Exception) {
            }
        }
    }

    private fun switchTab(tab: String) {
        currentTab = tab
        if (tab != "gallery") {
            selectedGalleryFolder = null
        }
        tabImages.setTextColor(if (tab == "images") 0xFFFFFFFF.toInt() else 0xAAFFFFFF.toInt())
        tabVideos.setTextColor(if (tab == "videos") 0xFFFFFFFF.toInt() else 0xAAFFFFFF.toInt())
        tabGallery.setTextColor(if (tab == "gallery") 0xFFFFFFFF.toInt() else 0xAAFFFFFF.toInt())
        tabSaved.setTextColor(if (tab == "saved") 0xFFFFFFFF.toInt() else 0xAAFFFFFF.toInt())
        tabAudio.setTextColor(if (tab == "audio") 0xFFFFFFFF.toInt() else 0xAAFFFFFF.toInt())
        when (tab) {
            "gallery" -> loadGalleryVideos()
            "audio" -> loadExtractedAudioFiles()
        }
        renderGrid()
    }

    private fun showSortDialog() {
        val options = arrayOf("Newest First", "Oldest First", "Name (A-Z)", "Name (Z-A)")
        AlertDialog.Builder(this)
            .setTitle("Sort Statuses")
            .setItems(options) { _, which ->
                sortCriteria = when (which) {
                    0 -> "time_desc"
                    1 -> "time_asc"
                    2 -> "name_asc"
                    else -> "name_desc"
                }
                renderGrid()
            }
            .show()
    }

    private fun showTimeFilterDialog() {
        val options = arrayOf("All Statuses", "Last 1 Hour", "Last 2 Hours", "Last 3 Hours", "Last 4 Hours", "Last 5 Hours", "Today Only")
        AlertDialog.Builder(this)
            .setTitle("Filter by Time")
            .setItems(options) { _, which ->
                selectedHourFilter = which
                btnTimeFilter.text = when (which) {
                    0 -> "Time: All ▾"
                    6 -> "Time: Today ▾"
                    else -> "Time: ${which}h ▾"
                }
                renderGrid()
            }
            .show()
    }

    private fun showSettingsDialog() {
        val prefs = getSharedPreferences("StatusSaverPrefs", Context.MODE_PRIVATE)
        val autoSaveSwitch = Switch(this).apply {
            text = "Auto-save Statuses on Refresh"
            isChecked = prefs.getBoolean("auto_save_enabled", false)
            setPadding(32, 32, 32, 32)
            setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean("auto_save_enabled", isChecked).apply()
                Toast.makeText(this@MainActivity, if (isChecked) "Auto-save Enabled" else "Auto-save Disabled", Toast.LENGTH_SHORT).show()
            }
        }

        AlertDialog.Builder(this)
            .setTitle("App Settings")
            .setView(autoSaveSwitch)
            .setPositiveButton("Done") { dialog, _ -> dialog.dismiss() }
            .show()
    }

    private fun sortFiles(files: List<StatusFile>): List<StatusFile> {
        return files.sortedWith(Comparator { f1, f2 ->
            when (sortCriteria) {
                "time_desc" -> f2.lastModified.compareTo(f1.lastModified)
                "time_asc" -> f1.lastModified.compareTo(f2.lastModified)
                "name_asc" -> f1.name.compareTo(f2.name)
                "name_desc" -> f2.name.compareTo(f1.name)
                else -> 0
            }
        })
    }

    private fun renderGrid() {
        gridLayout.removeAllViews()

        if (currentTab == "saved") {
            gridLayout.columnCount = 2
            renderSavedFilesGrid()
            return
        }

        if (currentTab == "audio") {
            gridLayout.columnCount = 2
            renderExtractedAudioGrid()
            return
        }

        if (currentTab == "gallery") {
            renderGallerySection()
            return
        }

        gridLayout.columnCount = 2
        val currentTime = System.currentTimeMillis()
        val filtered = sortFiles(allFiles.filter { fileObj ->
            val name = fileObj.name.lowercase()
            val matchesTab = when (currentTab) {
                "images" -> name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".png")
                "videos" -> name.endsWith(".mp4") || name.endsWith(".mkv") || name.endsWith(".avi")
                else -> false
            }

            if (!matchesTab) return@filter false

            val fileTime = fileObj.lastModified
            when (selectedHourFilter) {
                in 1..5 -> (currentTime - fileTime) <= (selectedHourFilter * 60 * 60 * 1000L)
                6 -> (currentTime - fileTime) <= (24 * 60 * 60 * 1000L)
                else -> true
            }
        })

        if (filtered.isEmpty()) {
            val emptyTv = TextView(this).apply {
                text = "\nNo files match this filter."
                textSize = 15f
                gravity = Gravity.CENTER
            }
            gridLayout.addView(emptyTv)
            return
        }

        val screenWidth = resources.displayMetrics.widthPixels
        val cardWidth = (screenWidth / 2) - 24

        for (i in filtered.indices) {
            val fileObj = filtered[i]

            val frameLayout = FrameLayout(this).apply {
                layoutParams = GridLayout.LayoutParams().apply {
                    width = cardWidth
                    height = (cardWidth * 1.45).toInt()
                    setMargins(8, 8, 8, 8)
                }
                setBackgroundColor(0xFFE0E0E0.toInt())
            }

            val previewView = ImageView(this).apply {
                layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
                scaleType = ImageView.ScaleType.CENTER_CROP
            }

            if (currentTab == "images") {
                Glide.with(this).load(fileObj.uri).into(previewView)
                previewView.setOnClickListener { openFullScreenGallery(filtered, i) }
            } else {
                Glide.with(this).asBitmap().load(fileObj.uri).into(previewView)
                previewView.setOnClickListener { openFullScreenGallery(filtered, i) }
            }

            val saveIcon = TextView(this).apply {
                text = " ⬇ "
                textSize = 18f
                setTextColor(0xFFFFFFFF.toInt())
                setBackgroundColor(0x66000000.toInt())
                setPadding(12, 6, 12, 6)
                layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT).apply {
                    gravity = Gravity.BOTTOM or Gravity.START
                    setMargins(8, 8, 8, 8)
                }
                setOnClickListener { saveToGallery(fileObj) }
            }

            val shareIcon = TextView(this).apply {
                text = " 📤 "
                textSize = 18f
                setTextColor(0xFFFFFFFF.toInt())
                setBackgroundColor(0x66000000.toInt())
                setPadding(12, 6, 12, 6)
                layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT).apply {
                    gravity = Gravity.BOTTOM or Gravity.END
                    setMargins(8, 8, 8, 8)
                }
                setOnClickListener { shareFile(fileObj.uri) }
            }

            frameLayout.addView(previewView)
            frameLayout.addView(saveIcon)
            frameLayout.addView(shareIcon)
            gridLayout.addView(frameLayout)
        }
    }

    private fun renderExtractedAudioGrid() {
        val currentTime = System.currentTimeMillis()
        val filteredAudio = sortFiles(extractedAudioFiles.filter { fileObj ->
            val fileTime = fileObj.lastModified
            if (fileTime <= 0L) return@filter true
            when (selectedHourFilter) {
                in 1..5 -> (currentTime - fileTime) <= (selectedHourFilter * 60 * 60 * 1000L)
                6 -> (currentTime - fileTime) <= (24 * 60 * 60 * 1000L)
                else -> true
            }
        })

        if (filteredAudio.isEmpty()) {
            val emptyTv = TextView(this).apply {
                text = "\nNo extracted audio files found."
                textSize = 15f
                gravity = Gravity.CENTER
            }
            gridLayout.addView(emptyTv)
            return
        }

        val screenWidth = resources.displayMetrics.widthPixels
        val cardWidth = (screenWidth / 2) - 24

        for (fileObj in filteredAudio) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(0xFFFFFFFF.toInt())
                setPadding(8, 8, 8, 8)
                layoutParams = GridLayout.LayoutParams().apply {
                    width = cardWidth
                    height = (cardWidth * 1.25).toInt()
                    setMargins(8, 8, 8, 8)
                }
            }

            val durationText = if (fileObj.durationMs > 0L) {
                " (${formatDurationMs(fileObj.durationMs.toInt())})"
            } else {
                ""
            }

            val audioTv = TextView(this).apply {
                text = "🎵\n${fileObj.name}$durationText"
                textSize = 12f
                gravity = Gravity.CENTER
                setPadding(8, 12, 8, 12)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
                setBackgroundColor(0xFFE8F5E9.toInt())
                setTextColor(0xFF2E7D32.toInt())
                setOnClickListener { playExtractedAudio(fileObj.uri, fileObj.name) }
            }

            val playBtn = Button(this).apply {
                text = "Play Audio 🎵"
                textSize = 11f
                setBackgroundColor(0xFF25D366.toInt())
                setTextColor(0xFFFFFFFF.toInt())
                setOnClickListener { playExtractedAudio(fileObj.uri, fileObj.name) }
            }

            val actionsRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = 4 }
            }

            val shareBtn = Button(this).apply {
                text = "📤 Share"
                textSize = 10.5f
                setBackgroundColor(0xFF128C7E.toInt())
                setTextColor(0xFFFFFFFF.toInt())
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = 2 }
                setOnClickListener { shareAudioFile(fileObj.uri) }
            }

            val deleteBtn = Button(this).apply {
                text = "🗑 Del"
                textSize = 10.5f
                setBackgroundColor(0xFFD32F2F.toInt())
                setTextColor(0xFFFFFFFF.toInt())
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = 2 }
                setOnClickListener { confirmAndDeleteAudio(fileObj) }
            }

            actionsRow.addView(shareBtn)
            actionsRow.addView(deleteBtn)

            card.addView(audioTv)
            card.addView(playBtn)
            card.addView(actionsRow)
            gridLayout.addView(card)
        }
    }

    private fun renderGallerySection() {
        val currentTime = System.currentTimeMillis()
        val timeFilteredVideos = galleryVideos.filter { fileObj ->
            val fileTime = fileObj.lastModified
            when (selectedHourFilter) {
                in 1..5 -> (currentTime - fileTime) <= (selectedHourFilter * 60 * 60 * 1000L)
                6 -> (currentTime - fileTime) <= (24 * 60 * 60 * 1000L)
                else -> true
            }
        }

        val activeFolder = selectedGalleryFolder
        if (activeFolder == null) {
            gridLayout.columnCount = 2
            val grouped = timeFilteredVideos.groupBy { it.folderName }
            val folderNames = grouped.keys.sortedBy { it.lowercase() }

            if (folderNames.isEmpty()) {
                val emptyTv = TextView(this).apply {
                    text = "\nNo video folders found in gallery."
                    textSize = 15f
                    gravity = Gravity.CENTER
                }
                gridLayout.addView(emptyTv)
                return
            }

            val screenWidth = resources.displayMetrics.widthPixels
            val cardWidth = (screenWidth / 2) - 24

            for (folderName in folderNames) {
                val folderItems = grouped[folderName].orEmpty()
                val thumbUri = folderItems.firstOrNull()?.uri

                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setBackgroundColor(0xFFFFFFFF.toInt())
                    setPadding(8, 8, 8, 8)
                    layoutParams = GridLayout.LayoutParams().apply {
                        width = cardWidth
                        height = (cardWidth * 1.15).toInt()
                        setMargins(8, 8, 8, 8)
                    }
                    setOnClickListener {
                        selectedGalleryFolder = folderName
                        renderGrid()
                    }
                }

                val thumbView = ImageView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setBackgroundColor(0xFFE0E0E0.toInt())
                }
                if (thumbUri != null) {
                    Glide.with(this).asBitmap().load(thumbUri).into(thumbView)
                }

                val labelView = TextView(this).apply {
                    text = "📁 $folderName (${folderItems.size})"
                    textSize = 12f
                    setTextColor(0xFF222222.toInt())
                    setPadding(4, 8, 4, 2)
                }

                card.addView(thumbView)
                card.addView(labelView)
                gridLayout.addView(card)
            }
        } else {
            gridLayout.columnCount = 1
            val backBtn = Button(this).apply {
                text = "◀ Back to Folders ($activeFolder)"
                textSize = 12f
                setBackgroundColor(0xFF128C7E.toInt())
                setTextColor(0xFFFFFFFF.toInt())
                layoutParams = GridLayout.LayoutParams().apply {
                    width = resources.displayMetrics.widthPixels - 48
                    setMargins(8, 4, 8, 12)
                }
                setOnClickListener {
                    selectedGalleryFolder = null
                    renderGrid()
                }
            }
            gridLayout.addView(backBtn)

            val folderGrid = GridLayout(this).apply {
                columnCount = 2
                layoutParams = GridLayout.LayoutParams().apply {
                    width = GridLayout.LayoutParams.MATCH_PARENT
                    height = GridLayout.LayoutParams.WRAP_CONTENT
                }
            }

            val folderVideos = sortFiles(timeFilteredVideos.filter { it.folderName == activeFolder })
            if (folderVideos.isEmpty()) {
                val emptyTv = TextView(this).apply {
                    text = "\nNo videos in $activeFolder."
                    textSize = 14f
                    gravity = Gravity.CENTER
                }
                folderGrid.addView(emptyTv)
                gridLayout.addView(folderGrid)
                return
            }

            val screenWidth = resources.displayMetrics.widthPixels
            val cardWidth = (screenWidth / 2) - 24

            for (i in folderVideos.indices) {
                val fileObj = folderVideos[i]

                val frameLayout = FrameLayout(this).apply {
                    layoutParams = GridLayout.LayoutParams().apply {
                        width = cardWidth
                        height = (cardWidth * 1.45).toInt()
                        setMargins(8, 8, 8, 8)
                    }
                    setBackgroundColor(0xFFE0E0E0.toInt())
                }

                val previewView = ImageView(this).apply {
                    layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                }

                Glide.with(this).asBitmap().load(fileObj.uri).into(previewView)
                previewView.setOnClickListener { openFullScreenGallery(folderVideos, i) }

                val extractIcon = TextView(this).apply {
                    text = " 🎵 "
                    textSize = 18f
                    setTextColor(0xFFFFFFFF.toInt())
                    setBackgroundColor(0x99000000.toInt())
                    setPadding(12, 6, 12, 6)
                    layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT).apply {
                        gravity = Gravity.BOTTOM or Gravity.START
                        setMargins(8, 8, 8, 8)
                    }
                    setOnClickListener { extractAudioFromVideo(fileObj) }
                }

                val shareIcon = TextView(this).apply {
                    text = " 📤 "
                    textSize = 18f
                    setTextColor(0xFFFFFFFF.toInt())
                    setBackgroundColor(0x66000000.toInt())
                    setPadding(12, 6, 12, 6)
                    layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT).apply {
                        gravity = Gravity.BOTTOM or Gravity.END
                        setMargins(8, 8, 8, 8)
                    }
                    setOnClickListener { shareFile(fileObj.uri) }
                }

                frameLayout.addView(previewView)
                frameLayout.addView(extractIcon)
                frameLayout.addView(shareIcon)
                folderGrid.addView(frameLayout)
            }

            gridLayout.addView(folderGrid)
        }
    }

    private fun renderSavedFilesGrid() {
        val savedFiles = mutableListOf<StatusFile>()
        val projection = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME)
        val sortOrder = "${MediaStore.MediaColumns.DATE_ADDED} DESC"

        val collections = listOf(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        )

        for (collection in collections) {
            contentResolver.query(collection, projection, null, null, sortOrder)?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: "media"
                    val contentUri = Uri.withAppendedPath(collection, id.toString())
                    savedFiles.add(StatusFile(contentUri, name, 0L))
                }
            }
        }

        if (savedFiles.isEmpty()) {
            val emptyTv = TextView(this).apply {
                text = "\nNo downloaded files or extracted audio yet."
                textSize = 15f
                gravity = Gravity.CENTER
            }
            gridLayout.addView(emptyTv)
            return
        }

        val screenWidth = resources.displayMetrics.widthPixels
        val cardWidth = (screenWidth / 2) - 24

        for (i in savedFiles.indices) {
            val fileObj = savedFiles[i]
            val nameLower = fileObj.name.lowercase()
            val isAudio = nameLower.endsWith(".mp3") || nameLower.endsWith(".m4a")

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(0xFFFFFFFF.toInt())
                setPadding(8, 8, 8, 8)
                layoutParams = GridLayout.LayoutParams().apply {
                    width = cardWidth
                    height = if (isAudio) (cardWidth * 0.8).toInt() else (cardWidth * 1.3).toInt()
                    setMargins(8, 8, 8, 8)
                }
            }

            if (isAudio) {
                val audioTv = TextView(this).apply {
                    text = "🎵\n${fileObj.name}"
                    textSize = 12f
                    gravity = Gravity.CENTER
                    setPadding(8, 24, 8, 24)
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
                    setBackgroundColor(0xFFE8F5E9.toInt())
                    setTextColor(0xFF2E7D32.toInt())
                }
                audioTv.setOnClickListener { playExtractedAudio(fileObj.uri, fileObj.name) }
                card.addView(audioTv)
            } else {
                val previewView = ImageView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setBackgroundColor(0xFFE0E0E0.toInt())
                }

                if (nameLower.endsWith(".mp4")) {
                    Glide.with(this).asBitmap().load(fileObj.uri).into(previewView)
                } else {
                    Glide.with(this).load(fileObj.uri).into(previewView)
                }

                previewView.setOnClickListener {
                    openFullScreenGallery(savedFiles, i)
                }
                card.addView(previewView)
            }

            val statusBtn = Button(this).apply {
                text = if (isAudio) "Play Audio 🎵" else "Saved ✓"
                textSize = 11f
                isEnabled = !isAudio
                setBackgroundColor(if (isAudio) 0xFF25D366.toInt() else 0xFF888888.toInt())
                setTextColor(0xFFFFFFFF.toInt())
                if (isAudio) {
                    setOnClickListener { playExtractedAudio(fileObj.uri, fileObj.name) }
                }
            }

            card.addView(statusBtn)
            gridLayout.addView(card)
        }
    }

    private fun formatDurationMs(ms: Int): String {
        val totalSeconds = (ms.coerceAtLeast(0)) / 1000
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }

    private fun shareAudioFile(uri: Uri) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "audio/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "Share Audio via"))
    }

    private fun playExtractedAudio(uri: Uri, title: String) {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
            gravity = Gravity.CENTER
            setBackgroundColor(0xFFFFFFFF.toInt())
            minimumWidth = (resources.displayMetrics.widthPixels * 0.82).toInt()
        }

        val titleView = TextView(this).apply {
            text = "Now Playing:\n$title"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(0xFF128C7E.toInt())
            setPadding(0, 0, 0, 16)
        }

        val seekBar = SeekBar(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val timeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 4; bottomMargin = 16 }
        }

        val elapsedTv = TextView(this).apply {
            text = "00:00"
            textSize = 12f
            setTextColor(0xFF555555.toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val totalTv = TextView(this).apply {
            text = "00:00"
            textSize = 12f
            setTextColor(0xFF555555.toInt())
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        timeRow.addView(elapsedTv)
        timeRow.addView(totalTv)

        val btnPlayPause = Button(this).apply {
            text = "⏸ Pause"
            textSize = 14f
            setBackgroundColor(0xFF25D366.toInt())
            setTextColor(0xFFFFFFFF.toInt())
        }

        layout.addView(titleView)
        layout.addView(seekBar)
        layout.addView(timeRow)
        layout.addView(btnPlayPause)
        dialog.setContentView(layout)

        val handler = Handler(Looper.getMainLooper())
        var mediaPlayer: MediaPlayer? = null
        var isUserSeeking = false

        val updateProgressRunnable = object : Runnable {
            override fun run() {
                val mp = mediaPlayer
                if (mp != null) {
                    try {
                        if (!isUserSeeking && mp.isPlaying) {
                            val pos = mp.currentPosition
                            seekBar.progress = pos
                            elapsedTv.text = formatDurationMs(pos)
                        }
                    } catch (_: IllegalStateException) {
                    }
                    handler.postDelayed(this, 250L)
                }
            }
        }

        try {
            mediaPlayer = MediaPlayer.create(this, uri)
            if (mediaPlayer != null) {
                val duration = mediaPlayer.duration.coerceAtLeast(0)
                seekBar.max = duration
                totalTv.text = formatDurationMs(duration)
                mediaPlayer.start()
                handler.post(updateProgressRunnable)
            } else {
                Toast.makeText(this, "Could not play audio", Toast.LENGTH_SHORT).show()
            }

            seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        elapsedTv.text = formatDurationMs(progress)
                    }
                }

                override fun onStartTrackingTouch(sb: SeekBar?) {
                    isUserSeeking = true
                }

                override fun onStopTrackingTouch(sb: SeekBar?) {
                    val targetPos = sb?.progress ?: 0
                    try {
                        mediaPlayer?.seekTo(targetPos)
                    } catch (_: IllegalStateException) {
                    }
                    isUserSeeking = false
                }
            })

            btnPlayPause.setOnClickListener {
                if (mediaPlayer?.isPlaying == true) {
                    mediaPlayer?.pause()
                    btnPlayPause.text = "▶ Play"
                } else {
                    mediaPlayer?.start()
                    btnPlayPause.text = "⏸ Pause"
                    handler.post(updateProgressRunnable)
                }
            }
            mediaPlayer?.setOnCompletionListener {
                btnPlayPause.text = "▶ Play"
                seekBar.progress = 0
                elapsedTv.text = "00:00"
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Could not play audio", Toast.LENGTH_SHORT).show()
        }

        dialog.setOnDismissListener {
            handler.removeCallbacks(updateProgressRunnable)
            try {
                mediaPlayer?.stop()
                mediaPlayer?.release()
            } catch (_: Exception) {
            }
            mediaPlayer = null
        }

        dialog.show()
    }

    private fun openFullScreenGallery(items: List<StatusFile>, initialIndex: Int) {
        var currentIndex = initialIndex
        var scaleFactor = 1.0f
        var isScaling = false
        var lastTouchX = 0f
        var lastTouchY = 0f
        var isDraggingPan = false

        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val rootContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF000000.toInt())
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }

        val overlayBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xCC000000.toInt())
            setPadding(16, 24, 16, 24)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val btnPrev = Button(this).apply {
            text = " ◀ "
            textSize = 14f
            setBackgroundColor(0x66FFFFFF.toInt())
            setTextColor(0xFFFFFFFF.toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(4, 0, 4, 0) }
        }

        val btnExtractAudio = Button(this).apply {
            text = " 🎵 "
            textSize = 14f
            setBackgroundColor(0x66444444.toInt())
            setTextColor(0xFFFFFFFF.toInt())
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(4, 0, 4, 0) }
        }

        val btnDownload = Button(this).apply {
            text = " ⬇ "
            textSize = 14f
            setBackgroundColor(0x66128C7E.toInt())
            setTextColor(0xFFFFFFFF.toInt())
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(4, 0, 4, 0) }
        }

        val btnShare = Button(this).apply {
            text = " 📤 "
            textSize = 14f
            setBackgroundColor(0x6625D366.toInt())
            setTextColor(0xFFFFFFFF.toInt())
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(4, 0, 4, 0) }
        }

        val btnNext = Button(this).apply {
            text = " ▶ "
            textSize = 14f
            setBackgroundColor(0x66FFFFFF.toInt())
            setTextColor(0xFFFFFFFF.toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(4, 0, 4, 0) }
        }

        overlayBar.addView(btnPrev)
        overlayBar.addView(btnExtractAudio)
        overlayBar.addView(btnDownload)
        overlayBar.addView(btnShare)
        overlayBar.addView(btnNext)

        val mediaContainer = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            clipChildren = true
            clipToPadding = true
        }

        val imageView = ImageView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            )
            scaleType = ImageView.ScaleType.FIT_CENTER
        }

        val videoView = android.widget.VideoView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            )
            visibility = View.GONE
        }

        mediaContainer.addView(imageView)
        mediaContainer.addView(videoView)

        rootContainer.addView(overlayBar)
        rootContainer.addView(mediaContainer)

        dialog.setContentView(rootContainer)

        fun clampPan(targetView: View) {
            if (scaleFactor <= 1.0f) {
                targetView.translationX = 0f
                targetView.translationY = 0f
                return
            }
            val maxTx = ((targetView.width * (scaleFactor - 1.0f)) / 2f).coerceAtLeast(0f)
            val maxTy = ((targetView.height * (scaleFactor - 1.0f)) / 2f).coerceAtLeast(0f)
            targetView.translationX = targetView.translationX.coerceIn(-maxTx, maxTx)
            targetView.translationY = targetView.translationY.coerceIn(-maxTy, maxTy)
        }

        fun applyZoom(targetView: View, newScale: Float) {
            val maxScale = if (targetView == videoView) 3.0f else 4.0f
            scaleFactor = newScale.coerceIn(1.0f, maxScale)
            targetView.scaleX = scaleFactor
            targetView.scaleY = scaleFactor
            clampPan(targetView)
        }

        fun resetZoom() {
            scaleFactor = 1.0f
            isDraggingPan = false
            imageView.scaleX = 1.0f
            imageView.scaleY = 1.0f
            imageView.translationX = 0f
            imageView.translationY = 0f
            videoView.scaleX = 1.0f
            videoView.scaleY = 1.0f
            videoView.translationX = 0f
            videoView.translationY = 0f
        }

        fun updateMediaView() {
            if (currentIndex < 0) currentIndex = 0
            if (currentIndex >= items.size) currentIndex = items.size - 1
            resetZoom()

            val currentFile = items[currentIndex]
            val nameLower = currentFile.name.lowercase()

            if (nameLower.endsWith(".mp4") || nameLower.endsWith(".mkv") || nameLower.endsWith(".avi")) {
                imageView.visibility = View.GONE
                videoView.visibility = View.VISIBLE
                btnExtractAudio.visibility = View.VISIBLE
                videoView.setVideoURI(currentFile.uri)
                videoView.setOnPreparedListener { mp ->
                    mp.start()
                }
                videoView.setOnCompletionListener { mp ->
                    mp.start()
                }
            } else {
                videoView.visibility = View.GONE
                btnExtractAudio.visibility = View.GONE
                videoView.stopPlayback()
                imageView.visibility = View.VISIBLE
                Glide.with(this).load(currentFile.uri).into(imageView)
            }
        }

        val scaleGestureDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                isScaling = true
                isDraggingPan = false
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val activeTarget: View = if (videoView.visibility == View.VISIBLE) videoView else imageView
                applyZoom(activeTarget, scaleFactor * detector.scaleFactor)
                return true
            }

            override fun onScaleEnd(detector: ScaleGestureDetector) {
                isScaling = false
            }
        })

        val gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            private val SWIPE_THRESHOLD = 80
            private val SWIPE_VELOCITY_THRESHOLD = 80

            override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                if (e1 == null || isScaling || scaleFactor > 1.05f || isDraggingPan) return false
                val diffX = e2.x - e1.x
                if (abs(diffX) > SWIPE_THRESHOLD && abs(velocityX) > SWIPE_VELOCITY_THRESHOLD) {
                    if (diffX > 0) {
                        if (currentIndex > 0) {
                            currentIndex--
                            updateMediaView()
                        }
                    } else {
                        if (currentIndex < items.size - 1) {
                            currentIndex++
                            updateMediaView()
                        }
                    }
                    return true
                }
                return false
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (!isScaling) {
                    resetZoom()
                    Toast.makeText(this@MainActivity, "Zoom reset", Toast.LENGTH_SHORT).show()
                    return true
                }
                return false
            }

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (videoView.visibility == View.VISIBLE && !isScaling) {
                    if (videoView.isPlaying) {
                        videoView.pause()
                        Toast.makeText(this@MainActivity, "Paused", Toast.LENGTH_SHORT).show()
                    } else {
                        videoView.start()
                        Toast.makeText(this@MainActivity, "Playing", Toast.LENGTH_SHORT).show()
                    }
                    return true
                }
                return false
            }
        })

        val touchListener = View.OnTouchListener { _, event ->
            scaleGestureDetector.onTouchEvent(event)
            gestureDetector.onTouchEvent(event)

            val activeTarget: View = if (videoView.visibility == View.VISIBLE) videoView else imageView
            if (event.pointerCount == 1 && !scaleGestureDetector.isInProgress && scaleFactor > 1.02f) {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        lastTouchX = event.x
                        lastTouchY = event.y
                        isDraggingPan = false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.x - lastTouchX
                        val dy = event.y - lastTouchY
                        if (abs(dx) > 6f || abs(dy) > 6f) {
                            isDraggingPan = true
                        }
                        if (isDraggingPan) {
                            activeTarget.translationX += dx
                            activeTarget.translationY += dy
                            clampPan(activeTarget)
                            lastTouchX = event.x
                            lastTouchY = event.y
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        isDraggingPan = false
                    }
                }
            }
            true
        }

        mediaContainer.setOnTouchListener(touchListener)
        videoView.setOnTouchListener(touchListener)
        imageView.setOnTouchListener(touchListener)

        btnExtractAudio.setOnClickListener {
            extractAudioFromVideo(items[currentIndex])
        }

        btnPrev.setOnClickListener {
            if (currentIndex > 0) {
                currentIndex--
                updateMediaView()
            } else {
                Toast.makeText(this, "First status", Toast.LENGTH_SHORT).show()
            }
        }

        btnNext.setOnClickListener {
            if (currentIndex < items.size - 1) {
                currentIndex++
                updateMediaView()
            } else {
                Toast.makeText(this, "Last status", Toast.LENGTH_SHORT).show()
            }
        }

        btnDownload.setOnClickListener { saveToGallery(items[currentIndex]) }
        btnShare.setOnClickListener { shareFile(items[currentIndex].uri) }

        dialog.setOnDismissListener {
            videoView.stopPlayback()
        }

        dialog.show()
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        updateMediaView()
    }

    private fun extractAudioFromVideo(fileObj: StatusFile) {
        try {
            val inputStream = contentResolver.openInputStream(fileObj.uri) ?: return
            val audioName = "Audio_${System.currentTimeMillis()}.mp3"

            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, audioName)
                put(MediaStore.MediaColumns.MIME_TYPE, "audio/mpeg")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_MUSIC)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }

            val targetUri = contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
            if (targetUri != null) {
                val outputStream = contentResolver.openOutputStream(targetUri)
                if (outputStream != null) {
                    inputStream.copyTo(outputStream)
                    outputStream.close()
                }
                inputStream.close()

                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                contentResolver.update(targetUri, values, null, null)

                loadExtractedAudioFiles()
                Toast.makeText(this, "Audio Extracted & Saved as MP3!", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Failed to create audio entry", Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Audio extraction failed: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun shareFile(uri: Uri) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "*/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "Share Status via"))
    }

    private fun saveToGallery(fileObj: StatusFile) {
        try {
            val inputStream = contentResolver.openInputStream(fileObj.uri) ?: return
            val name = fileObj.name
            val mimeType = if (name.endsWith(".mp4")) "video/mp4" else "image/jpeg"
            val folderDir = if (name.endsWith(".mp4")) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES

            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, folderDir)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }

            val collection = if (name.endsWith(".mp4")) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val targetUri = contentResolver.insert(collection, values)

            if (targetUri != null) {
                val outputStream: OutputStream? = contentResolver.openOutputStream(targetUri)
                if (outputStream != null) {
                    inputStream.copyTo(outputStream)
                    outputStream.close()
                }
                inputStream.close()

                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                contentResolver.update(targetUri, values, null, null)

                Toast.makeText(this, "Successfully Downloaded to Gallery!", Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Download failed", Toast.LENGTH_SHORT).show()
        }
    }
}
