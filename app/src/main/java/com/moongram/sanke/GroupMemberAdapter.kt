package com.moongram.sanke

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

/** Список участников группы/канала на экране «Информация о чате». */
class GroupMemberAdapter(
    private var members: List<GroupMember>,
) : RecyclerView.Adapter<GroupMemberAdapter.MemberViewHolder>() {

    fun submit(newMembers: List<GroupMember>) {
        members = newMembers
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MemberViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_member, parent, false)
        return MemberViewHolder(view)
    }

    override fun onBindViewHolder(holder: MemberViewHolder, position: Int) {
        val member = members[position]
        holder.name.text = member.name
        holder.role.text = member.role
        holder.role.visibility = if (member.role.isEmpty()) View.GONE else View.VISIBLE
    }

    override fun getItemCount(): Int = members.size

    class MemberViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val name: TextView = itemView.findViewById(R.id.tvMemberName)
        val role: TextView = itemView.findViewById(R.id.tvMemberRole)
    }
}
