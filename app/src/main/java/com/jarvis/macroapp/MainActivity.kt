package com.jarvis.macroapp

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.EditText
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.jarvis.macroapp.data.Macro
import com.jarvis.macroapp.data.MacroActionData
import com.jarvis.macroapp.data.MacroDatabase
import com.jarvis.macroapp.databinding.ActivityMainBinding
import com.jarvis.macroapp.service.JarvisVoiceService
import com.jarvis.macroapp.service.MacroAccessibilityService
import com.jarvis.macroapp.service.RecordingOverlayService
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var adapter: MacroAdapter
    private val gson = Gson()

    private val requestAudioPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startVoiceService()
        else Toast.makeText(this, "마이크 권한이 필요합니다", Toast.LENGTH_LONG).show()
    }

    private val requestNotifPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> checkAndRequestAudioPermission() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupRecyclerView()
        setupFab()
        observeMacros()
        updateStatusCards()

        // 권한 및 서비스 초기화
        requestPermissionsIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        updateStatusCards()
    }

    // ── UI 설정 ──────────────────────────────────────────────────────────

    private fun setupRecyclerView() {
        adapter = MacroAdapter(
            onPlay = { macro -> playMacro(macro) },
            onDelete = { macro -> confirmDelete(macro) }
        )
        binding.recyclerView.layoutManager = LinearLayoutManager(this)
        binding.recyclerView.adapter = adapter
    }

    private fun setupFab() {
        binding.fabAddMacro.setOnClickListener { showAddMacroDialog() }
        binding.btnEnableAccessibility.setOnClickListener { openAccessibilitySettings() }
        binding.btnEnableOverlay.setOnClickListener { openOverlaySettings() }
    }

    private fun observeMacros() {
        MacroDatabase.getDatabase(this).macroDao().getAllMacros().observe(this) { list ->
            adapter.submitList(list)
            binding.tvEmpty.visibility = if (list.isEmpty())
                android.view.View.VISIBLE else android.view.View.GONE
        }
    }

    private fun updateStatusCards() {
        val accessibilityOn = MacroAccessibilityService.isReady()
        val overlayOn = Settings.canDrawOverlays(this)

        binding.cardAccessibility.setCardBackgroundColor(
            ContextCompat.getColor(this, if (accessibilityOn) R.color.statusGreen else R.color.statusRed)
        )
        binding.tvAccessibilityStatus.text =
            if (accessibilityOn) "접근성 서비스: 활성화됨" else "접근성 서비스: 비활성화 (탭하여 설정)"

        binding.cardOverlay.setCardBackgroundColor(
            ContextCompat.getColor(this, if (overlayOn) R.color.statusGreen else R.color.statusRed)
        )
        binding.tvOverlayStatus.text =
            if (overlayOn) "오버레이 권한: 허용됨" else "오버레이 권한: 미허용 (탭하여 설정)"
    }

    // ── 매크로 관리 ───────────────────────────────────────────────────────

    private fun showAddMacroDialog() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "먼저 오버레이 권한을 허용해 주세요", Toast.LENGTH_SHORT).show()
            openOverlaySettings()
            return
        }

        val input = EditText(this).apply {
            hint = "매크로 이름 (예: 카톡보내기)"
            setPadding(50, 30, 50, 30)
        }
        AlertDialog.Builder(this)
            .setTitle("새 매크로 기록")
            .setMessage("매크로 이름을 입력하고 기록을 시작하세요.\n오버레이가 표시되면 기록할 동작을 터치하세요.")
            .setView(input)
            .setPositiveButton("기록 시작") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    startRecordingOverlay(name)
                } else {
                    Toast.makeText(this, "이름을 입력해 주세요", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun startRecordingOverlay(name: String) {
        val intent = Intent(this, RecordingOverlayService::class.java).apply {
            putExtra(RecordingOverlayService.EXTRA_MACRO_NAME, name)
        }
        startService(intent)
        // 앱을 백그라운드로 보내서 실제 화면이 보이게 함
        moveTaskToBack(true)
        Toast.makeText(this, "기록 시작! 원하는 위치를 터치하세요", Toast.LENGTH_LONG).show()
    }

    private fun playMacro(macro: Macro) {
        if (!MacroAccessibilityService.isReady()) {
            Toast.makeText(this, "접근성 서비스를 먼저 활성화해 주세요", Toast.LENGTH_SHORT).show()
            openAccessibilitySettings()
            return
        }
        val type = object : TypeToken<List<MacroActionData>>() {}.type
        val actions: List<MacroActionData> = gson.fromJson(macro.actionsJson, type)

        Toast.makeText(this, "'${macro.name}' 실행 중...", Toast.LENGTH_SHORT).show()
        moveTaskToBack(true) // 대상 앱이 보이도록 앱을 배경으로

        MacroAccessibilityService.playMacro(actions) {
            Toast.makeText(this, "'${macro.name}' 완료!", Toast.LENGTH_SHORT).show()
        }
    }

    private fun confirmDelete(macro: Macro) {
        AlertDialog.Builder(this)
            .setTitle("매크로 삭제")
            .setMessage("'${macro.name}' 매크로를 삭제할까요?")
            .setPositiveButton("삭제") { _, _ ->
                lifecycleScope.launch {
                    MacroDatabase.getDatabase(applicationContext).macroDao().deleteMacro(macro)
                }
            }
            .setNegativeButton("취소", null)
            .show()
    }

    // ── 권한 ──────────────────────────────────────────────────────────────

    private fun requestPermissionsIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
                requestNotifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        checkAndRequestAudioPermission()
    }

    private fun checkAndRequestAudioPermission() {
        when {
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                    == PackageManager.PERMISSION_GRANTED -> startVoiceService()
            else -> requestAudioPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startVoiceService() {
        startService(Intent(this, JarvisVoiceService::class.java))
    }

    private fun openAccessibilitySettings() {
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    private fun openOverlaySettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        startActivity(intent)
    }
}
