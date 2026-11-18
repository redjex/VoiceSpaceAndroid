"""Run LiveRecordingCheck with multi-speaker Russian speech (mono PCM16/16 kHz WAV or raw .pcm).

Requires grpcio, an SDK emulator with an authenticated local gRPC endpoint, installed
debug APK, opt-in test APK (`gradlew :app:installDebugAndroidTest -PmanualLiveCheck=true`),
and pinned weights in no_backup/speech-compact-v2/.
Usage: python tests/live/emulator_check.py SPEECH.wav PATH/TO/pid_EMULATOR.ini
"""
import os
import pathlib
import subprocess
import sys
import threading
import wave

import grpc


def varint(n):
    out = bytearray()
    while n >= 128:
        out.append((n & 127) | 128)
        n >>= 7
    out.append(n)
    return bytes(out)


def packets(data, stop):
    # Wire format from the SDK's emulator_controller.proto: AudioPacket.format
    # (samplingRate=16000, channels=Mono, format=AUD_FMT_S16), AudioPacket.audio.
    fmt = b'\x08' + varint(16000) + b'\x18\x01\x20\x01'  # MODE_REAL_TIME
    for offset in range(0, len(data), 640):
        if stop.is_set(): break
        payload = data[offset:offset + 640]
        yield b'\x0a' + varint(len(fmt)) + fmt + b'\x1a' + varint(len(payload)) + payload
        # The emulator only buffers ~300 ms. gRPC may accept data much faster
        # than the virtual microphone consumes it. Don't burst to catch up.
        stop.wait(len(payload) / 32000)


if __name__ == '__main__':
    audio, discovery = map(pathlib.Path, sys.argv[1:])
    if audio.suffix == '.pcm':
        with audio.open('rb') as source:
            data = source.read(60 * 32000)
    else:
        with wave.open(str(audio)) as wav:
            assert (wav.getframerate(), wav.getsampwidth(), wav.getnchannels()) == (16000, 2, 1)
            data = wav.readframes(60 * 16000)
    config = dict(line.split('=', 1) for line in discovery.read_text().splitlines() if '=' in line)
    adb = [str(pathlib.Path(os.environ['ANDROID_HOME']) / 'platform-tools' / 'adb'), '-s', 'emulator-' + config['port.serial']]
    subprocess.run(adb + ['shell', 'pm', 'grant', 'com.voicespace.app', 'android.permission.RECORD_AUDIO'], check=True)
    runner = 'com.voicespace.app.test/com.voicespace.app.LiveRecordingCheck'
    with grpc.insecure_channel('localhost:' + config['grpc.port']) as channel:
        inject = channel.stream_unary('/android.emulation.control.EmulatorController/injectAudio')
        with subprocess.Popen(adb + ['shell', 'am', 'instrument', '-w', '-r', '-e', 'injectAudio', '1', runner], stdout=subprocess.PIPE,
                              encoding='utf-8', errors='replace') as test:
            passed = False
            stop = threading.Event()
            injection = None
            def report(call):
                print('injectAudio:', call.code().name, call.details(), flush=True)
            for line in test.stdout:
                print(line.rstrip(), flush=True)
                if 'state=microphone ready' in line:
                    injection = inject.future(packets(data, stop), metadata=(('authorization', 'Bearer ' + config['grpc.token']),), timeout=85)
                    injection.add_done_callback(report)
                elif 'state=labels visible' in line:
                    stop.set()
                passed |= 'INSTRUMENTATION_CODE: -1' in line
            stop.set()
            if injection is not None:
                injection.result(timeout=10)  # Authentication, microphone contention, etc. are test failures.
            sys.exit(0 if passed and injection is not None and test.wait() == 0 else 1)
