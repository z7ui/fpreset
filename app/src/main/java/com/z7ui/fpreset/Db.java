package com.z7ui.fpreset;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

/** 复位记录：存在 App 私有目录的 SQLite 里，超过上限自动裁剪旧记录。 */
public final class Db extends SQLiteOpenHelper {

    private static final String NAME = "fpreset.db";
    private static final int VERSION = 2;

    /** 最多保留的记录条数，防止无限增长。 */
    public static final int MAX_EVENTS = 500;

    public static final String KIND_RESET = "reset";
    public static final String KIND_SF_OPEN = "sf_open";
    public static final String KIND_SF_LEAVE = "sf_leave";

    public static final String TRIGGER_MANUAL = "manual";
    public static final String TRIGGER_AUTO = "auto";
    public static final String TRIGGER_FINGERPRINT = "fingerprint";
    public static final String TRIGGER_SYSTEM = "system";

    public static final class Event {
        public final long id;
        public final long ts;
        public final String kind;
        public final String trigger;
        public final int ok;

        Event(long id, long ts, String kind, String trigger, int ok) {
            this.id = id;
            this.ts = ts;
            this.kind = kind;
            this.trigger = trigger;
            this.ok = ok;
        }
    }

    private static Db instance;

    public static synchronized Db get(Context ctx) {
        if (instance == null) {
            instance = new Db(ctx.getApplicationContext());
        }
        return instance;
    }

    private Db(Context ctx) {
        super(ctx, NAME, null, VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE events (" +
                "_id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "ts INTEGER NOT NULL," +
                "kind TEXT NOT NULL," +
                "trigger TEXT NOT NULL," +
                "ok INTEGER NOT NULL DEFAULT 1)");
        db.execSQL("CREATE INDEX idx_events_ts ON events(ts)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            // 旧版本把中文直接存进 trigger/kind，这里统一换成稳定代码，界面再翻译
            db.execSQL("UPDATE events SET trigger='manual' WHERE trigger='手动'");
            db.execSQL("UPDATE events SET trigger='auto' WHERE trigger='自动'");
            db.execSQL("UPDATE events SET trigger='fingerprint' WHERE trigger='指纹'");
            db.execSQL("UPDATE events SET trigger='system' WHERE trigger='系统'");
            db.execSQL("UPDATE events SET kind='reset' WHERE kind='reset'");
            db.execSQL("UPDATE events SET kind='sf_open' WHERE kind='sf_open'");
            db.execSQL("UPDATE events SET kind='sf_leave' WHERE kind='sf_leave'");
        }
    }

    /** 写入一条记录，并裁剪到上限。 */
    public void log(String kind, String trigger, boolean ok) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put("ts", System.currentTimeMillis());
        cv.put("kind", kind);
        cv.put("trigger", trigger);
        cv.put("ok", ok ? 1 : 0);
        db.insert("events", null, cv);
        db.execSQL("DELETE FROM events WHERE _id NOT IN "
                + "(SELECT _id FROM events ORDER BY ts DESC LIMIT " + MAX_EVENTS + ")");
    }

    public List<Event> recent(int limit) {
        int safe = Math.max(1, Math.min(limit, MAX_EVENTS));
        return query("SELECT * FROM (SELECT * FROM events ORDER BY ts DESC LIMIT " + safe + ") ORDER BY ts DESC");
    }

    public List<Event> all(int limit) {
        return query("SELECT * FROM events ORDER BY ts DESC LIMIT " + Math.max(1, Math.min(limit, MAX_EVENTS)));
    }

    private List<Event> query(String sql) {
        List<Event> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(sql, null)) {
            while (c.moveToNext()) {
                out.add(new Event(
                        c.getLong(c.getColumnIndexOrThrow("_id")),
                        c.getLong(c.getColumnIndexOrThrow("ts")),
                        c.getString(c.getColumnIndexOrThrow("kind")),
                        c.getString(c.getColumnIndexOrThrow("trigger")),
                        c.getInt(c.getColumnIndexOrThrow("ok"))));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public int count() {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM events", null)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    public int resetCount() {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT COUNT(*) FROM events WHERE kind='" + KIND_RESET + "' AND ok=1", null)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    public void clear() {
        getWritableDatabase().delete("events", null, null);
    }
}
