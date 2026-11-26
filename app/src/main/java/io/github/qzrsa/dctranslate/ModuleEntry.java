package io.github.qzrsa.dctranslate;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;
import io.github.qzrsa.dctranslate.core.Config;
import io.github.qzrsa.dctranslate.core.Scheduler;
import io.github.qzrsa.dctranslate.core.StateStore;
import io.github.qzrsa.dctranslate.core.TranslationCache;
import io.github.qzrsa.dctranslate.hooks.EmbedHooks;
import io.github.qzrsa.dctranslate.hooks.HookBridge;
import io.github.qzrsa.dctranslate.hooks.PollHooks;
import io.github.qzrsa.dctranslate.hooks.RerenderRegistry;
import io.github.qzrsa.dctranslate.hooks.StructurableTextFactory;
import io.github.qzrsa.dctranslate.hooks.TextRenderHook;

import java.lang.reflect.Executable;
import java.util.ArrayList;
import java.util.List;

/** LSPosed 模块入口：只在 com.discord 进程安装 hook，并支持热重载后重建。 */
public class ModuleEntry extends XposedModule {

    private static final String TAG = "DCTranslate";
    private static final String TARGET_PACKAGE = "com.discord";

    private final List<XposedInterface.HookHandle> hooks = new ArrayList<>();
    private volatile boolean installed;
    private volatile ClassLoader targetClassLoader;

    @Override
    public void onModuleLoaded(XposedModuleInterface.ModuleLoadedParam param) {
        // 只针对 Discord 进程，系统框架里不做任何事
    }

    @Override
    public void onPackageReady(XposedModuleInterface.PackageReadyParam param) {
        if (!TARGET_PACKAGE.equals(param.getPackageName()) || installed) return;
        targetClassLoader = param.getClassLoader();
        installed = install(targetClassLoader);
    }

    @Override
    public boolean onHotReloading(XposedModuleInterface.HotReloadingParam param) {
        try {
            // 只把界面还原成原文、清掉运行态，不在这里 unhook：
            // 旧句柄要留给 onHotReloaded 去反查目标 ClassLoader，
            // 提前卸掉会让新实例找不到 ClassLoader、hook 装不回去。
            TextRenderHook.reset();
            Scheduler.MainThread.clear();
            Scheduler.reset();
            HookBridge.get().reset();
            TranslationCache.get().clear();
            RerenderRegistry.clear();
            StructurableTextFactory.reset();
            hooks.clear();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    @Override
    public void onHotReloaded(XposedModuleInterface.HotReloadedParam param) {
        // 顺序很关键：先从旧句柄取出 ClassLoader，再卸句柄
        ClassLoader cl = targetClassLoader;
        if (cl == null) cl = classLoaderFrom(param.getOldHookHandles());
        for (XposedInterface.HookHandle handle : param.getOldHookHandles()) {
            try {
                handle.unhook();
            } catch (Throwable ignored) {
            }
        }
        if (cl != null) targetClassLoader = cl;

        StateStore.get().onNewGeneration();
        installed = false;

        if (targetClassLoader != null) {
            installed = install(targetClassLoader);
        } else {
            log(Log.WARN, TAG, "热重载后取不到 ClassLoader，需要重启一次 Discord 才能重新生效");
        }
    }

    private boolean install(ClassLoader cl) {
        try {
            StructurableTextFactory.init(cl);
            Scheduler.MainThread.install();
            reloadConfig();

            // Discord 356.x 起内部方法名被 R8 混淆，按名字反射的老路子绑不上；
            // setText 是框架重写方法、名字稳定，主链路走它。
            List<XposedInterface.HookHandle> text = TextRenderHook.install(this, cl);
            if (text.isEmpty()) {
                log(Log.ERROR, TAG, "未找到 MessageContentView.setText，可能是 Discord 版本不匹配");
                return false;
            }
            hooks.addAll(text);
            hooks.addAll(EmbedHooks.install(this, cl));
            hooks.addAll(PollHooks.install(this, cl));
            log(Log.INFO, TAG, "已安装 " + hooks.size() + " 个 hook");

            // 热重载/重新启用后，屏幕上已经渲染好的消息不会再触发 setText，
            // 这里主动扫一遍当前窗口把它们补翻，避免"看起来没生效"。
            new Handler(Looper.getMainLooper()).postDelayed(
                    TextRenderHook::retranslateVisible, 350L);
            return true;
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "安装 hook 失败: " + t);
            release();
            return false;
        }
    }

    private void release() {
        for (XposedInterface.HookHandle handle : hooks) {
            try {
                handle.unhook();
            } catch (Throwable ignored) {
            }
        }
        hooks.clear();
        TextRenderHook.reset();
        Scheduler.MainThread.clear();
        Scheduler.reset();
        HookBridge.get().reset();
        TranslationCache.get().clear();
        RerenderRegistry.clear();
        StructurableTextFactory.reset();
        installed = false;
    }

    private void reloadConfig() {
        try {
            HookBridge.get().updateConfig(Config.read(getRemotePreferences(Config.GROUP)));
        } catch (Throwable t) {
            log(Log.WARN, TAG, "读取配置失败: " + t);
        }
    }

    private static ClassLoader classLoaderFrom(List<XposedInterface.HookHandle> handles) {
        for (XposedInterface.HookHandle handle : handles) {
            try {
                Executable executable = handle.getExecutable();
                Class<?> declaring = executable == null ? null : executable.getDeclaringClass();
                if (declaring != null) return declaring.getClassLoader();
            } catch (Throwable ignored) {
            }
        }
        return null;
    }
}
