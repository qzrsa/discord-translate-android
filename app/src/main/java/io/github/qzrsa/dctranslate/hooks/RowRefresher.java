package io.github.qzrsa.dctranslate.hooks;

import android.view.View;
import android.view.ViewParent;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import io.github.qzrsa.dctranslate.core.Reflect;

/**
 * 重渲染之后让 RecyclerView 真正重排这一行。
 *
 * <p>Discord 的消息列表里有 bind 缓存（lastMessageContent），只调用 setMessageContent 不会刷新，
 * 需要清缓存 + notifyItemChanged + 强制 relayout 三步一起做。</p>
 */
final class RowRefresher {

    interface BoundIdLookup {
        String boundIdOf(View view);
    }

    private static final String CHAT_LIST_VIEW = "com.discord.chat.presentation.list.ChatListView";
    private static final String MESSAGE_VIEW = "com.discord.chat.presentation.message.MessageView";
    private static final String[] CONTENT_FIELDS =
            {"messageContentView", "embedView", "postPreviewEmbedView", "pollView"};
    private static final Set<String> PENDING = Collections.newSetFromMap(new ConcurrentHashMap<>());

    private RowRefresher() {
    }

    static void postInvalidateRow(final BoundIdLookup lookup, final String key, final View view) {
        if (view == null) return;
        final String token = key != null ? key : Integer.toHexString(System.identityHashCode(view));
        if (!PENDING.add(token)) return;
        boolean posted = view.post(() -> {
            try {
                if (key != null && !RerenderRegistry.stillBound(key, lookup.boundIdOf(view))) {
                    return;
                }
                invalidateRow(lookup, key, view);
                requestLayoutChain(view);
            } finally {
                PENDING.remove(token);
            }
        });
        if (!posted) PENDING.remove(token);
    }

    private static boolean ownsContent(Object holder, View view) {
        for (String f : CONTENT_FIELDS) {
            if (Reflect.getField(holder, f) == view) return true;
        }
        return false;
    }

    private static boolean invalidateRow(BoundIdLookup lookup, String key, View view) {
        if (view == null) return false;
        String bound = lookup.boundIdOf(view);
        if (key != null && !RerenderRegistry.stillBound(key, bound)) return false;
        try {
            ViewParent recycler = findRecyclerView(view);
            if (recycler == null) return false;
            Object holder = Reflect.call(findInherited(recycler.getClass(), "findContainingViewHolder", 1, View.class), recycler, view);
            if (holder == null || !ownsContent(holder, view)) return false;

            Object outerAdapter = Reflect.call(findInherited(recycler.getClass(), "getAdapter", 0), recycler);
            ViewParent chatList = findAncestor(view, CHAT_LIST_VIEW);
            if (outerAdapter == null || chatList == null) return false;

            Object chatAdapter = Reflect.call(findInherited(chatList.getClass(), "getAdapter", 0), chatList);
            Object chatHolder = Reflect.call(findInherited(chatList.getClass(), "findContainingViewHolder", 1, View.class), chatList, view);
            if (chatAdapter == null || chatHolder == null
                    || !Reflect.isInstanceOfName(Reflect.getField(chatHolder, "itemView"), MESSAGE_VIEW)) {
                return false;
            }

            Object bindingPos = Reflect.call(findInherited(chatHolder.getClass(), "getBindingAdapterPosition", 0), chatHolder);
            Object absolutePos = Reflect.call(findInherited(chatHolder.getClass(), "getAbsoluteAdapterPosition", 0), chatHolder);
            Object holderAdapter = Reflect.call(findInherited(chatHolder.getClass(), "getBindingAdapter", 0), chatHolder);
            int pos = bindingPos instanceof Integer ? (Integer) bindingPos : -1;
            int abs = absolutePos instanceof Integer ? (Integer) absolutePos : -1;
            if (abs >= 0) pos = abs;
            else if (holderAdapter != chatAdapter) pos = -1;
            if (pos < 0) return false;

            clearBindCache(holder);

            Object innerPos = Reflect.call(findInherited(holder.getClass(), "getBindingAdapterPosition", 0), holder);
            int inner = innerPos instanceof Integer ? (Integer) innerPos : -1;
            if (inner >= 0) {
                Method notify = findInherited(outerAdapter.getClass(), "notifyItemChanged", 1, int.class);
                if (notify != null) {
                    try {
                        notify.invoke(outerAdapter, inner);
                    } catch (Throwable ignored) {
                    }
                }
            }
            Method notifyChat = findInherited(chatAdapter.getClass(), "notifyItemChanged", 1, int.class);
            if (notifyChat == null) return false;
            notifyChat.invoke(chatAdapter, pos);
            scheduleRelayout(view);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static void scheduleRelayout(final View view) {
        if (view == null) return;
        try {
            view.post(() -> {
                try {
                    if (!view.isAttachedToWindow()) return;
                    View cur = view;
                    while (cur != null) {
                        cur.forceLayout();
                        Object parent = cur.getParent();
                        cur = parent instanceof View ? (View) parent : null;
                    }
                    requestLayoutChain(view);
                    forceRelayoutAncestor(view);
                    relayoutSelf(view);
                    view.invalidate();
                    dispatchRecyclerLayout(findRecyclerView(view));
                    dispatchRecyclerLayout(findAncestor(view, CHAT_LIST_VIEW));
                } catch (Throwable ignored) {
                }
            });
        } catch (Throwable ignored) {
        }
    }

    private static void clearBindCache(Object holder) {
        for (Class<?> c = holder.getClass(); c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField("lastMessageContent");
                f.setAccessible(true);
                f.set(holder, null);
                return;
            } catch (NoSuchFieldException ignored) {
                // 继续找父类
            } catch (Throwable t) {
                return;
            }
        }
    }

    private static Method findInherited(Class<?> cls, String name, int paramCount, Class<?>... types) {
        for (Class<?> c = cls; c != null; c = c.getSuperclass()) {
            Method m = Reflect.findMethod(c, name, paramCount, types);
            if (m != null && m.getName().equals(name)) return m;
        }
        return null;
    }

    private static ViewParent findRecyclerView(View view) {
        ViewParent p = view.getParent();
        for (int i = 0; i < 32 && p != null; i++) {
            if (Reflect.isInstanceOfName(p, "androidx.recyclerview.widget.RecyclerView")) return p;
            p = p.getParent();
        }
        return null;
    }

    private static ViewParent findAncestor(View view, String className) {
        ViewParent p = view.getParent();
        for (int i = 0; i < 32 && p != null; i++) {
            if (Reflect.isInstanceOfName(p, className)) return p;
            p = p.getParent();
        }
        return null;
    }

    private static void forceRelayoutAncestor(View view) {
        try {
            ViewParent p = view.getParent();
            for (int i = 0; i < 32 && p instanceof View; i++) {
                View v = (View) p;
                if (Reflect.isInstanceOfName(v, CHAT_LIST_VIEW)) {
                    v.forceLayout();
                    v.requestLayout();
                    return;
                }
                p = p.getParent();
            }
        } catch (Throwable ignored) {
        }
    }

    private static void relayoutSelf(View view) {
        if (view == null || !view.isAttachedToWindow()) return;
        try {
            int width = view.getWidth() > 0 ? view.getWidth() : view.getMeasuredWidth();
            if (width <= 0) return;
            view.forceLayout();
            view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int measured = view.getMeasuredHeight();
            if (measured > 0 && measured != view.getHeight()) {
                view.layout(view.getLeft(), view.getTop(), view.getLeft() + width, view.getTop() + measured);
            }
            Object parent = view.getParent();
            if (parent instanceof View) {
                ((View) parent).forceLayout();
                ((View) parent).requestLayout();
            }
        } catch (Throwable ignored) {
        }
    }

    private static void dispatchRecyclerLayout(ViewParent parent) {
        if (parent == null) return;
        try {
            Object suppressed = Reflect.getField(parent, "mLayoutSuppressed");
            Object depth = Reflect.getField(parent, "mInterceptRequestLayoutDepth");
            Object computing = Reflect.call(findInherited(parent.getClass(), "isComputingLayout", 0), parent);
            if (Boolean.FALSE.equals(suppressed) && depth instanceof Integer && (Integer) depth == 0
                    && !Boolean.TRUE.equals(computing)) {
                Method dispatch = findInherited(parent.getClass(), "dispatchLayout", 0);
                if (dispatch != null) dispatch.invoke(parent);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void requestLayoutChain(View view) {
        if (view == null) return;
        try {
            view.forceLayout();
            view.requestLayout();
            ViewParent p = view.getParent();
            for (int i = 0; i < 32 && p instanceof View; i++) {
                View v = (View) p;
                v.forceLayout();
                v.requestLayout();
                p = p.getParent();
            }
        } catch (Throwable ignored) {
        }
    }
}
