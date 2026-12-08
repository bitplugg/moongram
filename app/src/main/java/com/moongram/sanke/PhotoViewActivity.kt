package com.moongram.sanke

import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.moongram.sanke.databinding.ActivityPhotoViewBinding
import java.io.File

/** Полноэкранный просмотр скачанного изображения. */
class PhotoViewActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val binding = ActivityPhotoViewBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val path = intent.getStringExtra(EXTRA_PATH).orEmpty()
        binding.btnClose.setOnClickListener { finish() }

        if (path.isEmpty() || !File(path).exists()) {
            Toast.makeText(this, R.string.media_not_available, Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        // Картинка уже декодировалась в пузыре, здесь — в полный размер.
        val bitmap = MessageAdapter.MessageViewHolder.decodeSampledBitmap(path, FULLSCREEN_PX)
        if (bitmap == null) {
            Toast.makeText(this, R.string.media_not_available, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        binding.ivPhoto.setImageBitmap(bitmap)
    }

    companion object {
        const val EXTRA_PATH = "path"

        /** Максимальная сторона на весь экран — 2048px покрывает практически всё. */
        private const val FULLSCREEN_PX = 2048
    }
}
