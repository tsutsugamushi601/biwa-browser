/*
 * Copyright (C) 2017-2019 Hazuki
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

package jp.hazuki.yuzubrowser.legacy.pattern

import android.app.AlertDialog
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.AdapterView.OnItemClickListener
import android.widget.AdapterView.OnItemLongClickListener
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.legacy.pattern.action.BlockPatternAction
import jp.hazuki.yuzubrowser.legacy.utils.matcher.uncheckedNullable
import jp.hazuki.yuzubrowser.ui.app.ThemeActivity

abstract class PatternActivity<T : PatternChecker> : ThemeActivity(), View.OnClickListener, OnItemClickListener, OnItemLongClickListener {
    private lateinit var mManager: PatternManager<T>
    private lateinit var rootLayout: LinearLayout
    private lateinit var listView: ListView
    private lateinit var openOthersButton: Button
    private lateinit var webSettingButton: Button
    private lateinit var blockButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.pattern_list_activity)

        rootLayout = findViewById(R.id.rootLayout)
        listView = findViewById(R.id.listView)
        openOthersButton = findViewById(R.id.openOthersButton)
        webSettingButton = findViewById(R.id.webSettingButton)
        blockButton = findViewById(R.id.blockButton)

        listView.onItemClickListener = this
        listView.onItemLongClickListener = this
        openOthersButton.setOnClickListener(this)
        webSettingButton.setOnClickListener(this)
        blockButton.setOnClickListener(this)
    }

    protected fun setPatternManager(manager: PatternManager<T>) {
        mManager = manager
        listView.adapter = object : ArrayAdapter<T>(this, 0, mManager.list) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = convertView ?: layoutInflater.inflate(R.layout.activity_pattern_item, parent, false)
                val title = view.findViewById<TextView>(R.id.titleTextView)
                val action = view.findViewById<TextView>(R.id.actionTitleTextView)
                val checkBox = view.findViewById<CheckBox>(R.id.enableCheckBox)

                val item = getItem(position)
                if (item != null) {
                    title.text = item.getTitle(applicationContext)
                    action.text = item.getActionTitle(applicationContext)
                    checkBox.setOnCheckedChangeListener(null)
                    checkBox.isChecked = item.isEnable()
                    checkBox.isEnabled = true
                    checkBox.setOnCheckedChangeListener { _, b ->
                        mManager[position].setEnable(b)
                        saveAndNotifyDataSetChanged()
                    }
                } else {
                    title.setText(R.string.unknown)
                    action.setText(R.string.unknown)
                    checkBox.setOnCheckedChangeListener(null)
                    checkBox.isChecked = false
                    checkBox.isEnabled = false
                }

                return view
            }
        }
    }

    protected fun addHeaderView(view: View) {
        rootLayout.addView(view, 0)
    }

    override fun onClick(v: View) {
        if (v === openOthersButton)
            onClick(PatternAction.OPEN_OTHERS, null)
        else if (v === webSettingButton)
            onClick(PatternAction.WEB_SETTING, null)
        else if (v === blockButton)
            onClick(PatternAction.BLOCK, null)
    }

    override fun onItemClick(parent: AdapterView<*>, view: View, position: Int, id: Long) {
        val checker = mManager[position]
        onClick(checker.action.typeId, checker)
    }

    protected fun saveAndNotifyDataSetChanged() {
        mManager.save(applicationContext)
        (listView.adapter as ArrayAdapter<*>).notifyDataSetChanged()
    }

    override fun onItemLongClick(parent: AdapterView<*>, view: View, position: Int, id: Long): Boolean {
        AlertDialog.Builder(this)
            .setTitle(R.string.confirm)
            .setMessage(R.string.confirm_delete_action)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                mManager.remove(position)
                saveAndNotifyDataSetChanged()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        return true
    }

    protected open fun onClick(id: Int, checker: T?) {
        when (id) {
            PatternAction.OPEN_OTHERS -> getOpenOtherDialog(checker).show(supportFragmentManager, "open")
            PatternAction.WEB_SETTING -> getWebSettingDialog(checker).show(supportFragmentManager, "web")
            PatternAction.BLOCK -> settingBlockAction(checker, null)
        }
    }

    abstract fun makeActionChecker(pattern_action: PatternAction, header_view: View): T?

    protected fun getPosition(checker: T?): Int {
        return mManager.getIndex(checker)
    }

    internal fun add(id: Int, newChecker: T) {
        if (id >= 0) {
            mManager[id] = newChecker
        } else {
            mManager.add(newChecker)
        }
        saveAndNotifyDataSetChanged()
    }

    protected abstract fun getWebSettingDialog(checker: T?): DialogFragment

    protected abstract fun getOpenOtherDialog(checker: T?): DialogFragment

    protected open fun settingBlockAction(checker: T?, header_view: View?) {
        if (checker != null)
            return
        val action = BlockPatternAction()
        val new_checker = makeActionChecker(action, header_view!!)
        // makeActionChecker() returns null on a bad pattern; the Java code added it as it was.
        mManager.add(uncheckedNullable(new_checker))
        saveAndNotifyDataSetChanged()
    }
}
