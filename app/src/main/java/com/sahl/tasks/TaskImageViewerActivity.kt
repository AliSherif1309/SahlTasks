package com.sahl.tasks

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Matrix
import android.os.Build
import android.os.Bundle
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs

/**
 * Full-screen task image viewer with swipe navigation between multiple images, pinch/double-tap
 * zoom, share, optional delete, and proper edge-to-edge safe-area WindowInsets padding.
 */
class TaskImageViewerActivity : SahlActivity() {
    companion object {
        const val EXTRA_IMAGES = "images"
        const val EXTRA_INDEX = "index"
        const val EXTRA_ALLOW_DELETE = "allow_delete"
        const val EXTRA_DELETED_IMAGES = "deleted_images"

        fun intent(context: Context, images: List<String>, startIndex: Int = 0, allowDelete: Boolean = true): Intent =
            Intent(context, TaskImageViewerActivity::class.java)
                .putStringArrayListExtra(EXTRA_IMAGES, ArrayList(images))
                .putExtra(EXTRA_INDEX, startIndex)
                .putExtra(EXTRA_ALLOW_DELETE, allowDelete)
    }

    private lateinit var repo: TaskRepo
    private val images = mutableListOf<String>()
    private val deletedImages = ArrayList<String>()
    private var currentIndex = 0
    private var allowDelete = true

    private lateinit var imageView: ZoomImageView
    private lateinit var counterView: TextView
    private lateinit var prevBtn: ImageView
    private lateinit var nextBtn: ImageView
    private lateinit var deleteBtn: ImageView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repo = TaskRepo.get(this)

        val incoming = (savedInstanceState?.getStringArrayList(EXTRA_IMAGES)
            ?: intent?.getStringArrayListExtra(EXTRA_IMAGES)).orEmpty()
        images.addAll(TaskImages.sanitizeNames(incoming))
        deletedImages.addAll(savedInstanceState?.getStringArrayList(EXTRA_DELETED_IMAGES).orEmpty())
        allowDelete = intent?.getBooleanExtra(EXTRA_ALLOW_DELETE, true) ?: true
        currentIndex = (savedInstanceState?.getInt(EXTRA_INDEX) ?: intent?.getIntExtra(EXTRA_INDEX, 0) ?: 0)
            .coerceIn(0, (images.size - 1).coerceAtLeast(0))

        if (images.isEmpty()) {
            finish()
            return
        }

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }

        imageView = ZoomImageView(this) { direction ->
            if (images.size > 1) {
                val rtl = SahlUi.isArabic(this)
                val delta = if (rtl) -direction else direction
                val target = currentIndex + delta
                if (target in images.indices) {
                    currentIndex = target
                    renderCurrent()
                }
            }
        }
        root.addView(imageView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        // Overlay controls container padded by system bars & display cutout
        val overlay = FrameLayout(this)
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setBackgroundColor(0x66000000)
        }
        topBar.addView(SahlUi.iconButton(this, R.drawable.ic_close, getString(R.string.close), p, Color.WHITE) {
            finishWithResult()
        })
        counterView = SahlUi.label(this, "", p, 15f, bold = true, color = Color.WHITE).apply {
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
        }
        topBar.addView(counterView, SahlUi.lp(0, WRAP_CONTENT, 1f))
        topBar.addView(SahlUi.iconButton(this, R.drawable.ic_send, getString(R.string.share_image), p, Color.WHITE) {
            shareCurrent()
        })
        deleteBtn = SahlUi.iconButton(this, R.drawable.ic_delete, getString(R.string.remove_image), p, 0xFFFF8A8A.toInt()) {
            confirmDeleteCurrent()
        }.apply {
            visibility = if (allowDelete) View.VISIBLE else View.GONE
        }
        topBar.addView(deleteBtn)
        overlay.addView(topBar, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP))

        prevBtn = SahlUi.iconButton(this, R.drawable.ic_chevron_left, getString(R.string.image_prev), p, Color.WHITE) {
            if (currentIndex > 0) {
                currentIndex--
                renderCurrent()
            }
        }.apply {
            background = SahlUi.oval(0x66000000)
        }
        nextBtn = SahlUi.iconButton(this, R.drawable.ic_chevron_right, getString(R.string.image_next), p, Color.WHITE) {
            if (currentIndex < images.lastIndex) {
                currentIndex++
                renderCurrent()
            }
        }.apply {
            background = SahlUi.oval(0x66000000)
        }
        overlay.addView(prevBtn, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.START or Gravity.CENTER_VERTICAL).apply {
            marginStart = dp(10)
        })
        overlay.addView(nextBtn, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.END or Gravity.CENTER_VERTICAL).apply {
            marginEnd = dp(10)
        })

        SahlUi.applyInsets(overlay)
        root.addView(overlay, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        setContentView(root)
        SahlUi.applyFont(root)
        // Always use light icons on the pure-black viewer backdrop.
        if (Build.VERSION.SDK_INT >= 30) {
            val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(0, mask)
        }
        renderCurrent()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(EXTRA_IMAGES, ArrayList(images))
        outState.putStringArrayList(EXTRA_DELETED_IMAGES, deletedImages)
        outState.putInt(EXTRA_INDEX, currentIndex)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        finishWithResult()
    }

    private fun renderCurrent() {
        if (images.isEmpty()) {
            finishWithResult()
            return
        }
        currentIndex = currentIndex.coerceIn(0, images.lastIndex)
        val name = images[currentIndex]
        counterView.text = if (images.size > 1) {
            getString(R.string.image_counter_fmt, Fmt.number(this, currentIndex + 1), Fmt.number(this, images.size))
        } else {
            getString(R.string.attachments_title)
        }
        val showNav = images.size > 1
        prevBtn.visibility = if (showNav && currentIndex > 0) View.VISIBLE else View.GONE
        nextBtn.visibility = if (showNav && currentIndex < images.lastIndex) View.VISIBLE else View.GONE

        imageView.resetZoom()
        repo.io({
            TaskImages.decodeFull(applicationContext, name)
        }, { bmp ->
            if (!isDestroyed && images.getOrNull(currentIndex) == name) {
                if (bmp != null) {
                    imageView.setImageBitmap(bmp)
                } else {
                    imageView.setImageDrawable(null)
                    Toast.makeText(this, R.string.image_load_failed, Toast.LENGTH_SHORT).show()
                }
            }
        })
    }

    private fun shareCurrent() {
        val name = images.getOrNull(currentIndex) ?: return
        if (!TaskImages.exists(this, name)) {
            Toast.makeText(this, R.string.image_load_failed, Toast.LENGTH_SHORT).show()
            return
        }
        val uri = TaskImages.shareUri(this, name)
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri("", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivity(Intent.createChooser(share, getString(R.string.share_image))) }
    }

    private fun confirmDeleteCurrent() {
        val name = images.getOrNull(currentIndex) ?: return
        SahlUi.confirm(
            this,
            getString(R.string.remove_image),
            getString(R.string.remove_image_msg),
            getString(R.string.delete),
            danger = true,
        ) {
            images.removeAt(currentIndex)
            deletedImages.add(name)
            if (images.isEmpty()) finishWithResult() else renderCurrent()
        }
    }

    private fun finishWithResult() {
        if (deletedImages.isNotEmpty()) {
            setResult(RESULT_OK, Intent().putStringArrayListExtra(EXTRA_DELETED_IMAGES, deletedImages))
        }
        finish()
    }

    /** Lightweight ImageView with pinch zoom, double-tap toggle, panning, and swipe-to-page when unzoomed. */
    private class ZoomImageView(
        context: Context,
        private val onSwipePage: (Int) -> Unit,
    ) : ImageView(context) {
        private var currentScale = 1f
        private var transX = 0f
        private var transY = 0f
        private val minScale = 1f
        private val maxScale = 4f
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        private var lastX = 0f
        private var lastY = 0f
        private var downX = 0f
        private var downY = 0f
        private var dragging = false

        private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                currentScale = (currentScale * detector.scaleFactor).coerceIn(minScale, maxScale)
                if (currentScale <= 1.01f) {
                    currentScale = 1f; transX = 0f; transY = 0f
                }
                applyTransform()
                return true
            }
        })

        private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (currentScale > 1.2f) resetZoom()
                else {
                    currentScale = 2.5f
                    applyTransform()
                }
                return true
            }
        })

        init {
            scaleType = ScaleType.FIT_CENTER
        }

        fun resetZoom() {
            currentScale = 1f
            transX = 0f
            transY = 0f
            applyTransform()
        }

        private fun applyTransform() {
            scaleX = currentScale
            scaleY = currentScale
            val maxTx = (width * (currentScale - 1f)) / 2f
            val maxTy = (height * (currentScale - 1f)) / 2f
            transX = transX.coerceIn(-maxTx, maxTx)
            transY = transY.coerceIn(-maxTy, maxTy)
            translationX = transX
            translationY = transY
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            scaleDetector.onTouchEvent(event)
            gestureDetector.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX; downY = event.rawY
                    lastX = event.rawX; lastY = event.rawY
                    dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!scaleDetector.isInProgress) {
                        val dx = event.rawX - lastX
                        val dy = event.rawY - lastY
                        lastX = event.rawX; lastY = event.rawY
                        if (currentScale > 1.01f) {
                            transX += dx
                            transY += dy
                            applyTransform()
                            dragging = true
                        }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragging && !scaleDetector.isInProgress && currentScale <= 1.01f) {
                        val totalDx = event.rawX - downX
                        val totalDy = event.rawY - downY
                        if (abs(totalDx) > touchSlop * 4 && abs(totalDx) > abs(totalDy) * 1.5f) {
                            onSwipePage(if (totalDx < 0) 1 else -1)
                        }
                    }
                    dragging = false
                }
            }
            return true
        }
    }
}
