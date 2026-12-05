package jp.hazuki.yuzubrowser.legacy.utils.appinfo

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ListView
import androidx.fragment.app.ListFragment
import androidx.loader.app.LoaderManager
import androidx.loader.content.Loader

class ShortCutListFragment : ListFragment(), LoaderManager.LoaderCallbacks<ArrayList<AppInfo>> {

    private var mListener: OnShortCutSelectListener? = null
    private var adapter: AppInfoListAdapter? = null

    @Deprecated("Deprecated in Java")
    override fun onActivityCreated(savedInstanceState: Bundle?) {
        @Suppress("DEPRECATION")
        super.onActivityCreated(savedInstanceState)
        @Suppress("DEPRECATION")
        loaderManager.initLoader(0, null, this)
    }

    override fun onListItemClick(l: ListView, v: View, position: Int, id: Long) {
        val appInfo = adapter!!.getItem(position)
        val intent = Intent(Intent.ACTION_CREATE_SHORTCUT)
        intent.setClassName(appInfo.packageName!!, appInfo.className!!)
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQUEST_SHORTCUT)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        when (requestCode) {
            REQUEST_SHORTCUT -> if (resultCode == Activity.RESULT_OK) {
                if (data != null) mListener?.onShortCutSelected(data)
            }
        }
    }

    override fun onCreateLoader(id: Int, args: Bundle?): Loader<ArrayList<AppInfo>> {
        val intent = Intent(Intent.ACTION_CREATE_SHORTCUT)
        return AppListTask(activity!!, intent, false)
    }

    override fun onLoadFinished(loader: Loader<ArrayList<AppInfo>>, data: ArrayList<AppInfo>) {
        val adapter = AppInfoListAdapter(activity!!, data)
        this.adapter = adapter
        listAdapter = adapter
    }

    override fun onLoaderReset(loader: Loader<ArrayList<AppInfo>>) {}

    override fun onAttach(context: Context) {
        super.onAttach(context)
        try {
            mListener = activity as OnShortCutSelectListener?
        } catch (e: ClassCastException) {
            throw IllegalStateException(e)
        }
    }

    override fun onDetach() {
        super.onDetach()
        mListener = null
    }

    interface OnShortCutSelectListener {
        fun onShortCutSelected(data: Intent)
    }

    companion object {
        private const val REQUEST_SHORTCUT = 1
    }
}
