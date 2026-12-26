package com.duovolume.fold.app;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;
import android.util.Log;

import io.github.libxposed.service.XposedProvider;

/**
 * 框架通过它把服务接口交给界面。官方的 {@link XposedProvider} 谁都能调用，也不能继承，
 * 所以在外面包一层，只认 root 和 system，免得别的应用塞进假接口，让改过的设置不生效。
 */
public final class ServiceProvider extends ContentProvider {
    private final XposedProvider delegate = new XposedProvider();

    @Override
    public boolean onCreate() {
        delegate.attachInfo(getContext(), null);
        return true;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        int uid = Binder.getCallingUid();
        if (uid != Process.ROOT_UID && uid != Process.SYSTEM_UID) {
            Log.w("DuoVolume", "拒绝 uid " + uid + " 冒充框架");
            return null;
        }
        return delegate.call(method, arg, extras);
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sortOrder) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] args) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] args) {
        return 0;
    }
}
