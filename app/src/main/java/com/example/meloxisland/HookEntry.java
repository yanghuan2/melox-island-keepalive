package com.example.meloxisland;

import android.app.NotificationManager;
import android.content.Context;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Message;
import android.util.Log;

import java.util.List;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public class HookEntry implements IXposedHookLoadPackage {

    private static final String TAG = "MeloXIslandHook";
    private static final String TARGET_HOST = "com.vivo.musicwidgetmix";
    private static final String MELOX_PKG = "com.lladlam.melox.android";

    @Override
    public void handleLoadPackage(final XC_LoadPackage.LoadPackageParam lpparam) {
        if (!TARGET_HOST.equals(lpparam.packageName)) {
            return;
        }

        XposedBridge.log(TAG + ": hooking " + TARGET_HOST);
        hookIslandManager(lpparam.classLoader);
        hookNotificationManagerCancel(lpparam.classLoader);
    }

    private void hookIslandManager(ClassLoader cl) {
        Class<?> cls = XposedHelpers.findClassIfExists("t4.e", cl);
        if (cls == null) {
            XposedBridge.log(TAG + ": t4.e not found");
            return;
        }

        // 1. 拦截 l(int) 撤岛调用，并打印调用栈方便看是谁触发的
        XposedHelpers.findAndHookMethod(cls, "l", int.class, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                int reason = (Integer) param.args[0];
                Object pkgObj = XposedHelpers.getObjectField(param.thisObject, "f17892l");
                String pkg = pkgObj != null ? String.valueOf(pkgObj) : "";
                boolean playing = XposedHelpers.getBooleanField(param.thisObject, "f17889i");

                String stack = Log.getStackTraceString(new Throwable("cancel_trace"));
                XposedBridge.log(TAG + ": t4.e.l(" + reason + ") pkg=" + pkg + " playing=" + playing + "\n" + stack);

                if (MELOX_PKG.equals(pkg) && isMeloxActivelyPlaying(param.thisObject)) {
                    XposedBridge.log(TAG + ": blocked t4.e.l(" + reason + ") for MeloX");
                    param.setResult(null);
                }
            }
        });

        // 2. 拦截 Handler.handleMessage 中的 what == 101（5 秒延迟销毁）
        Class<?> handlerCls = XposedHelpers.findClassIfExists("t4.e$b", cl);
        if (handlerCls != null) {
            XposedHelpers.findAndHookMethod(handlerCls, "handleMessage", Message.class, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    Message msg = (Message) param.args[0];
                    if (msg != null && msg.what == 101) {
                        Object host = XposedHelpers.getObjectField(param.thisObject, "this$0");
                        if (host == null) {
                            // f2 包装类可能把 e 存在 mRef / 私有字段，兜底查 MediaSession
                            XposedBridge.log(TAG + ": e$b what=101 intercepted");
                            param.setResult(null);
                            return;
                        }
                        Object pkgObj = XposedHelpers.getObjectField(host, "f17892l");
                        String pkg = pkgObj != null ? String.valueOf(pkgObj) : "";
                        if (MELOX_PKG.equals(pkg) && isMeloxActivelyPlaying(host)) {
                            XposedBridge.log(TAG + ": dropped delayed 101 cancel for MeloX");
                            param.setResult(null);
                        }
                    }
                }
            });
        }

        // 3. 拦截 v(int op, int from) 中 op == 2 的主动移除
        XposedHelpers.findAndHookMethod(cls, "v", int.class, int.class, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                int op = (Integer) param.args[0];
                int from = (Integer) param.args[1];
                Object pkgObj = XposedHelpers.getObjectField(param.thisObject, "f17892l");
                String pkg = pkgObj != null ? String.valueOf(pkgObj) : "";
                if (op == 2 && MELOX_PKG.equals(pkg) && isMeloxActivelyPlaying(param.thisObject)) {
                    XposedBridge.log(TAG + ": blocked t4.e.v(op=2, from=" + from + ") for MeloX");
                    param.setResult(null);
                }
            }
        });
    }

    private void hookNotificationManagerCancel(ClassLoader cl) {
        XposedHelpers.findAndHookMethod(
                NotificationManager.class,
                "cancel",
                String.class,
                int.class,
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        String tag = (String) param.args[0];
                        int id = (Integer) param.args[1];
                        if ("VIVO_SUPERX_TAG".equals(tag) && id == 10001) {
                            XposedBridge.log(TAG + ": NM.cancel(VIVO_SUPERX_TAG, 10001) intercepted");
                            param.setResult(null);
                        }
                    }
                }
        );
    }

    private boolean isMeloxActivelyPlaying(Object host) {
        try {
            Context ctx = (Context) XposedHelpers.getObjectField(host, "f17888h");
            if (ctx == null) return false;
            MediaSessionManager msm = ctx.getSystemService(MediaSessionManager.class);
            if (msm == null) return false;
            List<MediaController> controllers = msm.getActiveSessions(null);
            for (MediaController mc : controllers) {
                if (MELOX_PKG.equals(mc.getPackageName())) {
                    PlaybackState state = mc.getPlaybackState();
                    if (state != null && state.getState() == PlaybackState.STATE_PLAYING) {
                        return true;
                    }
                }
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": session check failed: " + t.getMessage());
        }
        return false;
    }
}