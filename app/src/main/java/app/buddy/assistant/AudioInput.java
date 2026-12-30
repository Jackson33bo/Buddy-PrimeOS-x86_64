package app.buddy.assistant;

import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.util.Log;

/** Shared microphone setup for built-in voice input and the Linux/ChatGPT recording paths. */
final class AudioInput {
    private static final String TAG = "BuddyAudio";
    private static final int[] SOURCES = {
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.DEFAULT,
            MediaRecorder.AudioSource.VOICE_COMMUNICATION
    };

    private AudioInput() {
    }

    /** Opens and starts a recorder, trying Android source modes used by phones and x86 systems. */
    static AudioRecord open(Context context, String purpose, int rate, int channelMask, int encoding,
                            int... preferredSources) {
        if (context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, purpose + ": microphone permission missing");
            return null;
        }
        int minBuffer;
        try {
            minBuffer = AudioRecord.getMinBufferSize(rate, channelMask, encoding);
        } catch (RuntimeException e) {
            Log.e(TAG, purpose + ": getMinBufferSize failed", e);
            return null;
        }
        if (minBuffer <= 0) {
            Log.w(TAG, purpose + ": getMinBufferSize returned " + minBuffer + "; using a conservative buffer");
            minBuffer = rate;
        }
        int bufferBytes = Math.max(minBuffer * 2, rate * 2);
        logInputs(context, purpose);
        java.util.LinkedHashSet<Integer> sources = new java.util.LinkedHashSet<>();
        if (preferredSources != null) for (int source : preferredSources) sources.add(source);
        for (int source : SOURCES) sources.add(source);
        for (int source : sources) {
            AudioRecord record = null;
            try {
                record = new AudioRecord(source, rate, channelMask, encoding, bufferBytes);
                if (record.getState() != AudioRecord.STATE_INITIALIZED) {
                    Log.w(TAG, purpose + ": AudioRecord not initialized for source " + source);
                    record.release();
                    continue;
                }
                record.startRecording();
                if (record.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                    Log.w(TAG, purpose + ": startRecording did not enter RECORDING for source " + source);
                    record.release();
                    continue;
                }
                AudioDeviceInfo routed = record.getRoutedDevice();
                Log.i(TAG, purpose + ": AudioRecord ready, source=" + source + ", rate=" + rate
                        + ", routedInput=" + deviceName(routed));
                return record;
            } catch (SecurityException e) {
                Log.e(TAG, purpose + ": microphone permission was rejected by AudioRecord, source=" + source, e);
                if (record != null) record.release();
                return null;
            } catch (RuntimeException e) {
                Log.w(TAG, purpose + ": AudioRecord setup failed for source " + source, e);
                if (record != null) record.release();
            }
        }
        Log.e(TAG, purpose + ": no usable AudioRecord source; microphone device or audio HAL unavailable");
        return null;
    }

    static int read(AudioRecord record, String purpose, byte[] buffer) {
        try {
            int n = record.read(buffer, 0, buffer.length);
            if (n < 0) Log.e(TAG, purpose + ": AudioRecord.read returned " + n);
            return n;
        } catch (RuntimeException e) {
            Log.e(TAG, purpose + ": AudioRecord.read threw", e);
            return AudioRecord.ERROR_INVALID_OPERATION;
        }
    }

    /** A bounded startup probe; unlike a blocking first read, this cannot stall the UI indefinitely. */
    static int readAvailable(AudioRecord record, String purpose, byte[] buffer) {
        try {
            int n = record.read(buffer, 0, buffer.length, AudioRecord.READ_NON_BLOCKING);
            if (n < 0) Log.e(TAG, purpose + ": initial AudioRecord read returned " + n);
            return n;
        } catch (RuntimeException e) {
            Log.e(TAG, purpose + ": initial AudioRecord read threw", e);
            return AudioRecord.ERROR_INVALID_OPERATION;
        }
    }

    private static void logInputs(Context context, String purpose) {
        try {
            AudioManager manager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            AudioDeviceInfo[] inputs = manager == null ? new AudioDeviceInfo[0]
                    : manager.getDevices(AudioManager.GET_DEVICES_INPUTS);
            if (inputs.length == 0) {
                Log.w(TAG, purpose + ": Android reports no input devices; checking AudioRecord sources anyway");
                return;
            }
            for (AudioDeviceInfo input : inputs) {
                Log.i(TAG, purpose + ": input device type=" + input.getType() + ", name=" + deviceName(input));
            }
        } catch (RuntimeException e) {
            Log.w(TAG, purpose + ": could not enumerate input devices", e);
        }
    }

    static void logOutputs(Context context, String purpose) {
        try {
            AudioManager manager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            AudioDeviceInfo[] outputs = manager == null ? new AudioDeviceInfo[0]
                    : manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
            if (outputs.length == 0) {
                Log.w(TAG, purpose + ": Android reports no audio output devices");
                return;
            }
            for (AudioDeviceInfo output : outputs) {
                Log.i(TAG, purpose + ": output device type=" + output.getType() + ", name=" + deviceName(output));
            }
        } catch (RuntimeException e) {
            Log.w(TAG, purpose + ": could not enumerate output devices", e);
        }
    }

    private static String deviceName(AudioDeviceInfo device) {
        return device == null ? "not reported yet" : String.valueOf(device.getProductName());
    }
}
