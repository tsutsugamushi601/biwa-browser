package jp.hazuki.yuzubrowser.legacy.utils.appinfo

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ListView
import androidx.fragment.app.ListFragment
import androidx.loader.app.LoaderManager
import androidx.loader.content.Loader

class ApplicationListFragment : ListFragment(), LoaderManager.LoaderCallbacks<ArrayList<AppInfo>> {

    private var adapter: AppInfoListAdapter? = null
    private var mListener: OnAppSelectListener? = null

    @Deprecated("Deprecated in Java")
    override fun onActivityCreated(savedInstanceState: Bundle?) {
        @Suppress("DEPRECATION")
        super.onActivityCreated(savedInstanceState)
        @Suppress("DEPRECATION")
        loaderManager.initLoader(0, null, this)
    }

    override fun onListItemClick(l: ListView, v: View, position: Int, id: Long) {
        val listener = mListener
        if (listener != null) {
            val appInfo = adapter!!.getItem(position)
            listener.onAppSelected(arguments!!.getInt(TYPE, -1), appInfo)
        }
    }

    override fun onCreateLoader(id: Int, args: Bundle?): Loader<ArrayList<AppInfo>> {
        @Suppress("DEPRECATION")
        val target = arguments!!.getParcelable<Intent>(INTENT)
        return AppListTask(activity!!, target, false)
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
            mListener = activity as OnAppSelectListener?
        } catch (e: ClassCastException) {
            throw IllegalStateException(e)
        }
    }

    override fun onDetach() {
        super.onDetach()
        mListener = null
    }

    interface OnAppSelectListener {
        fun onAppSelected(type: Int, info: AppInfo)
    }

    companion object {
        private const val TYPE = "type"
        private const val INTENT = "Intent"

        @JvmStatic
        fun newInstance(intent: Intent): ApplicationListFragment {
            val fragment = ApplicationListFragment()
            val bundle = Bundle()
            bundle.putParcelable(INTENT, intent)
            fragment.arguments = bundle
            return fragment
        }

        @JvmStatic
        fun newInstance(type: Int, intent: Intent): ApplicationListFragment {
            val fragment = ApplicationListFragment()
            val bundle = Bundle()
            bundle.putInt(TYPE, type)
            bundle.putParcelable(INTENT, intent)
            fragment.arguments = bundle
            return fragment
        }
    }
}
