/*
 *  Squeezelite Android
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 *
 */

package org.lyrion.squeezelite;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;

import androidx.annotation.RequiresApi;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Watches where media audio goes (for PlayerService's check that Android Auto gets it), and in debug builds logs it
 * with which players are playing (other apps' without their names or devices), whenever that changes. Android keeps
 * only the last few minutes of this, so a sound heard from the phone's speaker (e.g. as Android Auto connects or
 * disconnects) could not be explained later.
 */
@RequiresApi(api = Build.VERSION_CODES.P)
class AudioRouteLog {
    private final AudioManager audioManager;
    private final String ownUid = "u/pid:" + Process.myUid() + "/";
    private final Runnable onChange;
    private String last = null;

    private final AudioManager.AudioPlaybackCallback callback = new AudioManager.AudioPlaybackCallback() {
        @Override
        public void onPlaybackConfigChanged(List<AudioPlaybackConfiguration> configs) {
            if (BuildConfig.DEBUG) {
                log(configs);
            }
            onChange.run();
        }
    };

    AudioRouteLog(Context context, Runnable onChange) {
        audioManager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        this.onChange = onChange;
    }

    void start() {
        if (null!=audioManager) {
            audioManager.registerAudioPlaybackCallback(callback, new Handler(Looper.getMainLooper()));
            if (BuildConfig.DEBUG) {
                log(audioManager.getActivePlaybackConfigurations());
            }
        }
    }

    void stop() {
        if (null!=audioManager) {
            audioManager.unregisterAudioPlaybackCallback(callback);
        }
    }

    // Also called when an Android Auto session starts or ends, which changes where media goes
    void logNow(String why) {
        if (BuildConfig.DEBUG && null!=audioManager) {
            last = null;
            Utils.debug(why);
            log(audioManager.getActivePlaybackConfigurations());
        }
    }

    private void log(List<AudioPlaybackConfiguration> configs) {
        List<String> playing = new ArrayList<>();
        for (AudioPlaybackConfiguration config : configs) {
            String text = config.toString();
            if (!text.contains("state:started")) {
                continue;
            }
            AudioAttributes attr = config.getAudioAttributes();
            String devices = devices(config, text);
            playing.add((text.contains(ownUid) ? "this app " : "") + usageName(attr.getUsage()) +
                    ("?".equals(devices) ? "" : " -> " + devices));
        }
        Collections.sort(playing);
        String line = "playing: " + (playing.isEmpty() ? "nothing" : String.join(", ", playing)) +
                "; media goes to: " + mediaRoute();
        if (!line.equals(last)) {
            last = line;
            Utils.debug(line);
        }
    }

    private static final Pattern DEVICE_IDS = Pattern.compile("deviceIds:\\[([0-9, ]*)\\]");

    // Other apps' configurations come without their device (getAudioDeviceInfo() is null), but their text has the ids
    private String devices(AudioPlaybackConfiguration config, String text) {
        AudioDeviceInfo device = config.getAudioDeviceInfo();
        if (null!=device) {
            return typeName(device.getType());
        }
        Matcher m = DEVICE_IDS.matcher(text);
        if (!m.find() || m.group(1).trim().isEmpty()) {
            return "?";
        }
        AudioDeviceInfo[] outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
        List<String> names = new ArrayList<>();
        for (String id : m.group(1).split(",")) {
            String name = "device " + id.trim();
            for (AudioDeviceInfo output : outputs) {
                if (String.valueOf(output.getId()).equals(id.trim())) {
                    name = typeName(output.getType());
                    break;
                }
            }
            names.add(name);
        }
        return String.join("+", names);
    }

    /** Whether media would play on the phone's own speaker now (Android 13+; false if unknown). */
    boolean mediaGoesToSpeaker() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || null==audioManager) {
            return false;
        }
        try {
            List<AudioDeviceInfo> devices = audioManager.getAudioDevicesForAttributes(
                    new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build());
            for (AudioDeviceInfo device : devices) {
                if (AudioDeviceInfo.TYPE_BUILTIN_SPEAKER==device.getType()) {
                    return true;
                }
            }
        } catch (Exception e) {
            Utils.warn("Failed to read the media route", e);
        }
        return false;
    }

    private String mediaRoute() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return "?";
        }
        try {
            List<AudioDeviceInfo> devices = audioManager.getAudioDevicesForAttributes(
                    new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build());
            List<String> names = new ArrayList<>();
            for (AudioDeviceInfo device : devices) {
                names.add(typeName(device.getType()));
            }
            return names.isEmpty() ? "nothing" : String.join("+", names);
        } catch (Exception e) {
            return "? (" + e.getMessage() + ")";
        }
    }

    private static String usageName(int usage) {
        switch (usage) {
            case AudioAttributes.USAGE_MEDIA: return "media";
            case AudioAttributes.USAGE_GAME: return "game";
            case AudioAttributes.USAGE_NOTIFICATION: return "notification";
            case AudioAttributes.USAGE_NOTIFICATION_RINGTONE: return "ringtone";
            case AudioAttributes.USAGE_ALARM: return "alarm";
            case AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE: return "navigation";
            case AudioAttributes.USAGE_ASSISTANCE_SONIFICATION: return "system sound";
            case AudioAttributes.USAGE_ASSISTANT: return "assistant";
            case AudioAttributes.USAGE_VOICE_COMMUNICATION: return "call";
            case AudioAttributes.USAGE_UNKNOWN: return "unknown";
            default: return "usage " + usage;
        }
    }

    private static String typeName(int type) {
        switch (type) {
            case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER: return "SPEAKER";
            case AudioDeviceInfo.TYPE_BUILTIN_EARPIECE: return "earpiece";
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP: return "bluetooth";
            case AudioDeviceInfo.TYPE_BLUETOOTH_SCO: return "bluetooth call";
            case AudioDeviceInfo.TYPE_BLE_HEADSET: return "bluetooth LE";
            case AudioDeviceInfo.TYPE_REMOTE_SUBMIX: return "remote submix (Android Auto)";
            case AudioDeviceInfo.TYPE_BUS: return "bus";
            case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
            case AudioDeviceInfo.TYPE_WIRED_HEADSET: return "wired";
            case AudioDeviceInfo.TYPE_USB_DEVICE:
            case AudioDeviceInfo.TYPE_USB_HEADSET: return "usb";
            default: return "type " + type;
        }
    }
}
