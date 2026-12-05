package com.z7ui.fpreset;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

/** 复位记录：存在 App 私有目录的 SQLite 里。 */
public final class Db extends SQLiteOpenHelper {

    private static final String NAME = "fpreset.db";
    private static final int VERSION = 1;

    public static final class Event {
        public final long id;
        public final long ts;
        public final String kind;     // reset / sf_open / sf_leave
        public final String trigger;  // 手动 / 自动 / 系统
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
    }

    public void log(String kind, String trigger, boolean ok) {
        ContentValues cv = new ContentValues();
        cv.put("ts", System.currentTimeMillis());
        cv.put("kind", kind);
        cv.put("trigger", trigger);
        cv.put("ok", ok ? 1 : 0);
        getWritableDatabase().insert("events", null, cv);
    }

    public List<Event> recent(int limit) {
        return query("SELECT * FROM (SELECT * FROM events ORDER BY ts DESC LIMIT " + limit + ") ORDER BY ts DESC");
    }

    public List<Event> all(int limit) {
        return query("SELECT * FROM events ORDER BY ts DESC LIMIT " + limit);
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
        try (Cursor c = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM events WHERE kind='reset'", null)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    public void clear() {
        getWritableDatabase().delete("events", null, null);
    }
}
