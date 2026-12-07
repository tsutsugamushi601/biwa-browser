/*
 * Copyright (C) 2017-2021 Hazuki
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package jp.hazuki.yuzubrowser.legacy.speeddial.view

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import jp.hazuki.yuzubrowser.core.utility.utils.ImageUtils
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.legacy.databinding.FragmentEditSpeeddialBinding
import jp.hazuki.yuzubrowser.legacy.speeddial.SpeedDial
import jp.hazuki.yuzubrowser.legacy.speeddial.WebIcon
import java.io.IOException

class SpeedDialSettingActivityEditFragment : Fragment() {

    private lateinit var speedDial: SpeedDial
    private var mCallBack: SpeedDialEditCallBack? = null
    private var goBack: GoBackController? = null

    private var viewBinding: FragmentEditSpeeddialBinding? = null

    private val binding: FragmentEditSpeeddialBinding
        get() = viewBinding!!

    private val pickIcon = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { onIconPicked(it) }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        viewBinding = FragmentEditSpeeddialBinding.inflate(layoutInflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val arguments = arguments ?: throw IllegalArgumentException()

        speedDial = arguments.getSerializable(DATA) as? SpeedDial ?: SpeedDial()

        binding.apply {
            superFrameLayout.setOnImeShownListener { visible -> bottomBar.visibility = if (visible) View.GONE else View.VISIBLE }

            name.setText(speedDial.title)
            url.setText(speedDial.url)

            val iconBitmap = speedDial.icon
                ?: WebIcon.createIcon(ImageUtils.getBitmapFromVectorDrawable(activity, R.drawable.ic_public_white_24dp))

            icon.setImageBitmap(iconBitmap.bitmap)

            useFavicon.isChecked = speedDial.isFavicon
            setIconEnable(!speedDial.isFavicon)

            useFavicon.setOnCheckedChangeListener { _, isChecked ->
                speedDial.isFavicon = isChecked
                setIconEnable(!isChecked)
            }

            icon.setOnClickListener {
                // The system photo picker needs no storage permission. The old
                // "com.android.camera.action.CROP" step is gone: few phones still have it.
                pickIcon.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }

            okButton.setOnClickListener {
                mCallBack?.run {
                    speedDial.title = name.text.toString()
                    speedDial.url = url.text.toString()
                    onEdited(speedDial)
                }
            }

            cancelButton.setOnClickListener {
                goBack?.run {
                    goBack()
                }
            }
        }
    }

    private fun setIconEnable(enable: Boolean) {
        binding.icon.apply {
            isEnabled = enable
            alpha = if (enable) 1.0f else 0.6f
        }
    }

    /** Decodes the picked picture at a small size; WebIcon trims it to a 200px square. */
    private fun decodeIcon(context: Context, uri: Uri): Bitmap? {
        val resolver = context.contentResolver
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= ICON_DECODE_SIZE && bounds.outHeight / (sample * 2) >= ICON_DECODE_SIZE) {
                sample *= 2
            }
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        } catch (e: IOException) {
            null
        } catch (e: SecurityException) {
            null
        }
    }

    private fun onIconPicked(uri: Uri?) {
        uri ?: return
        val context = context ?: return
        val bitmap = decodeIcon(context, uri)
        if (bitmap == null) {
            Toast.makeText(context, R.string.failed, Toast.LENGTH_SHORT).show()
            return
        }
        val webIcon = WebIcon.createIcon(bitmap)
        speedDial.icon = webIcon
        viewBinding?.icon?.setImageBitmap(webIcon.bitmap)
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        try {
            mCallBack = activity as SpeedDialEditCallBack
            goBack = activity as GoBackController
        } catch (e: ClassCastException) {
            throw IllegalStateException(e)
        }
    }

    override fun onDetach() {
        super.onDetach()
        mCallBack = null
        goBack = null
    }

    internal interface GoBackController {
        fun goBack(): Boolean
    }

    companion object {
        private const val DATA = "dat"
        private const val ICON_DECODE_SIZE = 400

        fun newInstance(speedDial: SpeedDial): androidx.fragment.app.Fragment {
            val fragment = SpeedDialSettingActivityEditFragment()
            val bundle = Bundle()
            bundle.putSerializable(DATA, speedDial)
            fragment.arguments = bundle
            return fragment
        }
    }
}
