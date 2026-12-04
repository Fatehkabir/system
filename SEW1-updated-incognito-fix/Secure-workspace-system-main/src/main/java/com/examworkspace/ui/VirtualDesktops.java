package com.examworkspace.ui;

import com.sun.jna.Function;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.Guid;
import com.sun.jna.platform.win32.Ole32;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.platform.win32.WinUser;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;

/**
 * Minimal wrapper around the documented Windows {@code IVirtualDesktopManager}
 * COM interface (shobjidl_core.h, Windows 10/11). Used to pull the exam window
 * onto whatever virtual desktop the student swiped to, instead of letting the
 * empty desktop stay on screen.
 *
 * <p>Every method is best-effort: on any failure it returns null/false and the
 * guard falls back to plain activation. Must be used from ONE thread (the guard
 * watchdog thread), which initialises COM for itself.</p>
 */
final class VirtualDesktops {

    private static final Guid.CLSID CLSID_VIRTUAL_DESKTOP_MANAGER =
            new Guid.CLSID("{aa509086-5ca9-4c25-8f95-589d3c07b48a}");
    private static final Guid.IID IID_IVIRTUAL_DESKTOP_MANAGER =
            new Guid.IID("{a5cd92ff-29be-454c-8d04-d82879fb3f1b}");

    // vtable slots after IUnknown (QueryInterface, AddRef, Release)
    private static final int SLOT_IS_ON_CURRENT = 3;
    private static final int SLOT_GET_DESKTOP_ID = 4;
    private static final int SLOT_MOVE_TO_DESKTOP = 5;

    private static final int COINIT_MULTITHREADED = 0x0;
    private static final int CLSCTX_INPROC_SERVER = 0x1;
    private static final int CLSCTX_LOCAL_SERVER = 0x4;

    private Pointer manager;
    private boolean initTried;

    private boolean ensure() {
        if (manager != null) {
            return true;
        }
        if (initTried) {
            return false;
        }
        initTried = true;
        try {
            Ole32.INSTANCE.CoInitializeEx(null, COINIT_MULTITHREADED);
            PointerByReference ref = new PointerByReference();
            var hr = Ole32.INSTANCE.CoCreateInstance(CLSID_VIRTUAL_DESKTOP_MANAGER, null,
                    CLSCTX_INPROC_SERVER | CLSCTX_LOCAL_SERVER, IID_IVIRTUAL_DESKTOP_MANAGER, ref);
            if (hr.intValue() != 0 || ref.getValue() == null) {
                return false;
            }
            manager = ref.getValue();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private int call(int slot, Object... args) {
        Pointer vtbl = manager.getPointer(0);
        Function f = Function.getFunction(vtbl.getPointer((long) slot * Native.POINTER_SIZE),
                Function.ALT_CONVENTION);
        Object[] full = new Object[args.length + 1];
        full[0] = manager;
        System.arraycopy(args, 0, full, 1, args.length);
        return f.invokeInt(full);
    }

    /** TRUE / FALSE, or null when unknown. */
    Boolean isOnCurrentDesktop(WinDef.HWND hwnd) {
        if (hwnd == null || !ensure()) {
            return null;
        }
        try {
            IntByReference on = new IntByReference();
            int hr = call(SLOT_IS_ON_CURRENT, hwnd, on);
            return hr == 0 ? on.getValue() != 0 : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Desktop id of a window, or null. */
    Guid.GUID desktopOf(WinDef.HWND hwnd) {
        if (hwnd == null || !ensure()) {
            return null;
        }
        try {
            Guid.GUID.ByReference id = new Guid.GUID.ByReference();
            int hr = call(SLOT_GET_DESKTOP_ID, hwnd, id);
            if (hr != 0) {
                return null;
            }
            id.read();
            return isZero(id) ? null : new Guid.GUID(id);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Moves a window OWNED BY THIS PROCESS to the given desktop. */
    boolean move(WinDef.HWND hwnd, Guid.GUID desktop) {
        if (hwnd == null || desktop == null || !ensure()) {
            return false;
        }
        try {
            Guid.GUID.ByReference ref = new Guid.GUID.ByReference(desktop);
            ref.write();
            return call(SLOT_MOVE_TO_DESKTOP, hwnd, ref) == 0;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Id of the desktop currently on screen, found with a tiny invisible probe
     * window (an empty desktop has no other window to ask). Null when unknown.
     */
    Guid.GUID currentDesktopId() {
        if (!ensure()) {
            return null;
        }
        WinDef.HWND probe = null;
        try {
            int exStyle = 0x00080000 /* LAYERED: invisible until attributes set */
                    | 0x08000000 /* NOACTIVATE */ | 0x00000020 /* TRANSPARENT */ | 0x00000080 /* TOOLWINDOW */;
            probe = User32.INSTANCE.CreateWindowEx(exStyle, "STATIC", "", 0x80000000 /* WS_POPUP */,
                    0, 0, 1, 1, null, null, null, null);
            if (probe == null) {
                return null;
            }
            User32.INSTANCE.ShowWindow(probe, 4 /* SW_SHOWNOACTIVATE */);
            WinUser.MSG msg = new WinUser.MSG();
            for (int i = 0; i < 6; i++) {
                while (User32.INSTANCE.PeekMessage(msg, probe, 0, 0, 1 /* PM_REMOVE */)) {
                    User32.INSTANCE.TranslateMessage(msg);
                    User32.INSTANCE.DispatchMessage(msg);
                }
                Guid.GUID id = desktopOf(probe);
                if (id != null) {
                    return id;
                }
                Thread.sleep(15);
            }
            return null;
        } catch (Throwable t) {
            return null;
        } finally {
            if (probe != null) {
                try {
                    User32.INSTANCE.DestroyWindow(probe);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static boolean isZero(Guid.GUID g) {
        if (g.Data1 != 0 || g.Data2 != 0 || g.Data3 != 0) {
            return false;
        }
        for (byte b : g.Data4) {
            if (b != 0) {
                return false;
            }
        }
        return true;
    }
}
