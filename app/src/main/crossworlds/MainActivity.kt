
package com.cyndyr.crossworlds

import android.app.Activity
import android.os.Bundle
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.provider.DocumentsContract

class MainActivity : Activity() {

    private val background = Color.rgb(9, 10, 16)
    private val panel = Color.rgb(22, 24, 35)
    private val accent = Color.rgb(167, 139, 250)
    private val white = Color.WHITE
    private val muted = Color.rgb(155, 160, 180)

    private lateinit var container: LinearLayout
    private val importedGames = mutableListOf<GameEntry>()

    private data class GameEntry(
        val title: String,
        val uri: String
    )

    private val preferences by lazy {
        getSharedPreferences("crossworlds_library", MODE_PRIVATE)
    }

    private val folderPicker =
        registerForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()
        ) { uri ->
            uri?.let { selected ->
                importGameFolder(selected, pendingGameTitle)
            }
        }

    private var pendingGameTitle = "GameMaker Game"

    private external fun nativeRuntimeVersion(): String

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        try {
            System.loadLibrary("crossworlds")
        } catch (error: UnsatisfiedLinkError) {
            Toast.makeText(
                this,
                "Native runtime bridge unavailable",
                Toast.LENGTH_LONG
            ).show()
        }

        loadLibrary()
        buildInterface()
    }

    private fun loadLibrary() {
        importedGames.clear()

        preferences.getStringSet("games", emptySet())
            ?.forEach { entry ->
                val parts = entry.split("|", limit = 2)
                if (parts.size == 2) {
                    importedGames.add(
                        GameEntry(parts[0], parts[1])
                    )
                }
            }
    }

    private fun saveLibrary() {
        val entries = importedGames.map {
            "${it.title}|${it.uri}"
        }.toSet()

        preferences.edit()
            .putStringSet("games", entries)
            .apply()
    }

    private fun importGameFolder(uri: Uri, title: String) {
        try {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )

            if (importedGames.any { it.uri == uri.toString() }) {
                Toast.makeText(
                    this,
                    "This folder is already imported.",
                    Toast.LENGTH_SHORT
                ).show()
                return
            }

            importedGames.add(
                GameEntry(title, uri.toString())
            )

            saveLibrary()
            buildInterface()

            Toast.makeText(
                this,
                "$title folder imported.",
                Toast.LENGTH_SHORT
            ).show()

        } catch (error: Exception) {
            Toast.makeText(
                this,
                "Import failed: ${error.message}",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun chooseGame(title: String) {
        pendingGameTitle = title
        folderPicker.launch(null)
    }

    private fun buildInterface() {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(background)
            isFillViewport = true
        }

        container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(22, 28, 22, 32)
        }

        scroll.addView(container)
        setContentView(scroll)

        addText("CROSSWORLDS", 30f, white, true)
        addText(
            "YOUR GAMES. YOUR WORLDS.",
            12f,
            accent,
            true
        )

        addSpace(32)

        addText("GAME LIBRARY", 18f, white, true)
        addText(
            "Your imported PC games appear here.",
            13f,
            muted
        )

        addSpace(18)

        addGameImportButton("Import Undertale", "Undertale")
        addGameImportButton("Import Deltarune", "Deltarune")
        addGameImportButton("Import GameMaker Project", "GameMaker Game")

        addSpace(28)

        addText("IMPORTED GAMES", 18f, white, true)
        addSpace(10)

        if (importedGames.isEmpty()) {
            addText(
                "Your library is empty. Import a game folder to get started.",
                14f,
                muted
            )
        } else {
            importedGames.forEach { game ->
                addGameEntry(game)
            }
        }

        addSpace(28)

        addText("RUNTIME STATUS", 18f, white, true)

        val runtimeStatus = try {
            nativeRuntimeVersion()
        } catch (error: UnsatisfiedLinkError) {
            "Native bridge not loaded"
        }

        addText(runtimeStatus, 13f, muted)

        addSpace(28)

        addText("CROSSWORLDS 0.1.0", 12f, muted, true)
        addText(
            "Independent Android GameMaker compatibility project.",
            12f,
            muted
        )
    }

    private fun addGameImportButton(label: String, title: String) {
        val button = Button(this).apply {
            text = label
            textSize = 14f
            setTextColor(white)
            setBackgroundColor(panel)
            isAllCaps = false
            setOnClickListener {
                chooseGame(title)
            }
        }

        val params = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            58
        )
        params.topMargin = 10
        container.addView(button, params)
    }

    private fun addGameEntry(game: GameEntry) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 16, 16, 16)
            setBackgroundColor(panel)
        }

        val title = TextView(this).apply {
            text = game.title
            textSize = 17f
            setTextColor(white)
        }

        val location = TextView(this).apply {
            text = Uri.parse(game.uri).lastPathSegment
                ?: "Imported game folder"
            textSize = 11f
            setTextColor(muted)
        }

        val status = TextView(this).apply {
            text = "IMPORTED • RUNTIME NOT YET CONNECTED"
            textSize = 10f
            setTextColor(accent)
            setPadding(0, 8, 0, 0)
        }

        card.addView(title)
        card.addView(location)
        card.addView(status)

        val params = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        params.topMargin = 10
        container.addView(card, params)
    }

    private fun addText(
        value: String,
        size: Float,
        color: Int,
        bold: Boolean = false
    ) {
        val view = TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            gravity = Gravity.START
            if (bold) {
                setTypeface(null, android.graphics.Typeface.BOLD)
            }
        }

        container.addView(view)
    }

    private fun addSpace(height: Int) {
        val spacer = View(this)
        container.addView(
            spacer,
            LinearLayout.LayoutParams(
                1,
                height
            )
        )
    }
}

