package com.example.ytdl;

import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** One synchronous worker-thread call. No URLs, filenames or command strings cross Binder. */
public final class HlsRemuxService extends Service {
    private static final String TOKEN = "com.example.ytdl.HlsRemuxService";
    private static final int RUN = IBinder.FIRST_CALL_TRANSACTION;

    private final Binder worker = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                throws RemoteException {
            if (code != RUN) return super.onTransact(code, data, reply, flags);
            data.enforceInterface(TOKEN);
            long id = data.readLong();
            String error = null;
            try {
                PublicHls.remux(HlsRemuxService.this, id,
                        new java.io.File(PublicHls.directory(HlsRemuxService.this, id), "local.m3u8"),
                        () -> {});
            } catch (IOException | RuntimeException | LinkageError failure) {
                error = "Conversion failed";
                if ((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
                    String detail = failure.toString();
                    error = detail.substring(0, Math.min(1500, detail.length()));
                }
            }
            reply.writeNoException();
            reply.writeString(error);
            return true;
        }
    };

    @Override public IBinder onBind(Intent intent) { return worker; }

    private static final class Connection implements ServiceConnection {
        final CountDownLatch ready = new CountDownLatch(1);
        volatile IBinder binder;
        @Override public void onServiceConnected(ComponentName name, IBinder service) {
            binder = service;
            ready.countDown();
        }
        @Override public void onServiceDisconnected(ComponentName name) {
            binder = null;
            ready.countDown();
        }
        @Override public void onBindingDied(ComponentName name) { onServiceDisconnected(name); }
        @Override public void onNullBinding(ComponentName name) { onServiceDisconnected(name); }
    }

    static void convert(Context context, long id) throws IOException {
        Connection connection = new Connection();
        if (!context.bindService(new Intent(context, HlsRemuxService.class), connection,
                Context.BIND_AUTO_CREATE)) throw new IOException("Converter unavailable");
        try {
            if (!connection.ready.await(15, TimeUnit.SECONDS)) throw new IOException("Converter timeout");
            IBinder remote = connection.binder;
            if (remote == null) throw new IOException("Converter disconnected");
            Parcel request = Parcel.obtain();
            Parcel result = Parcel.obtain();
            try {
                request.writeInterfaceToken(TOKEN);
                request.writeLong(id);
                if (!remote.transact(RUN, request, result, 0)) throw new IOException("Converter unavailable");
                result.readException();
                String error = result.readString();
                if (error != null) throw new IOException(error);
            } finally {
                request.recycle();
                result.recycle();
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("Conversion interrupted", interrupted);
        } catch (RemoteException failure) {
            throw new IOException("Converter stopped", failure);
        } finally {
            context.unbindService(connection);
        }
    }
}
