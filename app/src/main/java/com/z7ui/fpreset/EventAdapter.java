package com.z7ui.fpreset;

import android.content.Context;
import android.text.format.DateFormat;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

public class EventAdapter extends RecyclerView.Adapter<EventAdapter.VH> {

    private final List<Db.Event> items = new ArrayList<>();

    public void submit(List<Db.Event> list) {
        items.clear();
        if (list != null) {
            items.addAll(list);
        }
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_event, parent, false);
        return new VH(v);
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        Db.Event e = items.get(position);
        h.title.setText(titleOf(h.itemView.getContext(), e));
        h.time.setText(DateFormat.format("MM-dd HH:mm", new Date(e.ts)).toString());
    }

    private String titleOf(Context ctx, Db.Event e) {
        if (Db.KIND_RESET.equals(e.kind)) {
            String trigger = triggerLabel(ctx, e.trigger);
            return e.ok == 1
                    ? ctx.getString(R.string.record_reset_format, trigger)
                    : ctx.getString(R.string.record_reset_failed_format, trigger);
        }
        if (Db.KIND_SF_OPEN.equals(e.kind)) {
            return ctx.getString(R.string.record_sf_open);
        }
        if (Db.KIND_SF_LEAVE.equals(e.kind)) {
            return ctx.getString(R.string.record_sf_leave);
        }
        // 未知类型保持原样显示，方便排查
        return e.kind;
    }

    private String triggerLabel(Context ctx, String trigger) {
        if (trigger == null) {
            return "";
        }
        switch (trigger) {
            case Db.TRIGGER_MANUAL:
                return ctx.getString(R.string.trigger_manual);
            case Db.TRIGGER_AUTO:
                return ctx.getString(R.string.trigger_auto);
            case Db.TRIGGER_FINGERPRINT:
                return ctx.getString(R.string.trigger_fingerprint);
            case Db.TRIGGER_SYSTEM:
                return ctx.getString(R.string.trigger_system);
            // 兼容尚未迁移的旧数据
            case "手动":
                return ctx.getString(R.string.trigger_manual);
            case "自动":
                return ctx.getString(R.string.trigger_auto);
            case "指纹":
                return ctx.getString(R.string.trigger_fingerprint);
            case "系统":
                return ctx.getString(R.string.trigger_system);
            default:
                return trigger;
        }
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class VH extends RecyclerView.ViewHolder {
        final TextView title;
        final TextView time;

        VH(@NonNull View itemView) {
            super(itemView);
            title = itemView.findViewById(R.id.tv_event_title);
            time = itemView.findViewById(R.id.tv_event_time);
        }
    }
}
