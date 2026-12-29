/*
 * VLC Redesign, casting to DLNA TVs: such a TV as one of libvlc's devices, so that the cast list, the casting
 * screen and the player treat it as they treat a Chromecast. In libvlc's package because only there one can be made.
 *
 * libvlc 3 has no output for it and there is nothing native behind it: it never goes to the native media player
 * (PlayerController plays on it with DlnaPlayback).
 *
 * This program is free software; you can redistribute it and/or modify it under the terms of the GNU General
 * Public License as published by the Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.
 */
package org.videolan.libvlc;

import org.videolan.vlc.cast.DlnaDevice;

public final class DlnaRenderer extends RendererItem {

    public final DlnaDevice device;

    public DlnaRenderer(DlnaDevice device) {
        // (the reference tells two devices apart: the high bit is in no pointer)
        super(device.getName(), "dlna", null, LIBVLC_RENDERER_CAN_AUDIO | LIBVLC_RENDERER_CAN_VIDEO,
                Long.MIN_VALUE | (device.getId().hashCode() & 0xffffffffL));
        this.device = device;
    }

    /** nothing native to release (VLCObject's check would end the app) */
    @Override
    protected void finalize() {}

    @Override
    protected void onReleaseNative() {}
}
