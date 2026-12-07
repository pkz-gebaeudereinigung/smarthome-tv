package community.smarthometv

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.view.*
import android.widget.*

data class Row(val label: String,val action: (() -> Unit)? = null)

class Screen(val activity: Activity) {
    val root = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Color.rgb(15,26,31))
        setPadding(dp(48),dp(24),dp(48),dp(20))
    }
    fun dp(n: Int) = (activity.resources.displayMetrics.density * n).toInt()
    private var list: ListView? = null
    fun page(title: String, rows: List<Row>) {
        root.removeAllViews()
        root.addView(TextView(activity).apply {
            text = title; textSize = 32f; setTextColor(Color.WHITE); setTypeface(null,Typeface.BOLD)
        })
        val menu = ListView(activity).apply {
            isFocusable = true
            dividerHeight = dp(3)
            selector = android.graphics.drawable.ColorDrawable(Color.rgb(24,104,112))
            adapter = object: BaseAdapter() {
                override fun getCount() = rows.size
                override fun getItem(position: Int) = rows[position]
                override fun getItemId(position: Int) = position.toLong()
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    return ((convertView as? TextView) ?: TextView(activity).apply {
                        setTextColor(Color.WHITE); textSize = 23f; gravity = Gravity.CENTER_VERTICAL
                        minHeight = dp(54); setPadding(dp(14),dp(6),dp(14),dp(6))
                    }).apply { text = rows[position].label.take(1200) }
                }
            }
            setOnItemClickListener { _,_,i,_ -> rows[i].action?.invoke() }
        }
        list = menu
        root.addView(menu,LinearLayout.LayoutParams(-1,0,1f))
        menu.requestFocus()
    }
}
