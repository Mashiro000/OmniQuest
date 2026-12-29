using NAudio.CoreAudioApi;
using NAudio.Wave;

namespace OmniQuestCompanion.Services;

/// <summary>
/// Windows WASAPI Loopback system audio capture (48kHz stereo 16-bit PCM)
/// + 3-way routing ("headset" mutes local Windows speakers and restores on disconnect;
/// "both" plays on both; "computer" disables loopback).
/// </summary>
public sealed class WindowsAudioController : IDisposable
{
    private readonly object _lock = new();
    private WasapiLoopbackCapture? _capture;
    private bool _weMutedSpeaker;
    private bool _previousMuteState;
    private string _audioMode = "headset";
    private Action<byte[], int>? _onPcmChunk;

    public void Start(string audioMode, Action<byte[], int> onPcmChunk)
    {
        lock (_lock)
        {
            StopLocked();
            _audioMode = audioMode;
            _onPcmChunk = onPcmChunk;
            ApplySpeakerMuteLocked(audioMode == "headset");
            if (audioMode != "computer")
            {
                StartCaptureLocked();
            }
        }
    }

    public void UpdateAudioMode(string audioMode)
    {
        lock (_lock)
        {
            _audioMode = audioMode;
            ApplySpeakerMuteLocked(audioMode == "headset");
            if (audioMode == "computer")
            {
                StopCaptureOnlyLocked();
            }
            else if (_capture is null && _onPcmChunk is not null)
            {
                StartCaptureLocked();
            }
        }
    }

    public void Stop()
    {
        lock (_lock)
        {
            StopLocked();
        }
    }

    public void Dispose() => Stop();

    private void StartCaptureLocked()
    {
        try
        {
            var capture = new WasapiLoopbackCapture();
            var srcFormat = capture.WaveFormat;
            capture.DataAvailable += (_, e) =>
            {
                if (e.BytesRecorded <= 0 || _audioMode == "computer") return;
                var cb = _onPcmChunk;
                if (cb is null) return;

                var pcm = ConvertTo48kStereoPcm16(e.Buffer, e.BytesRecorded, srcFormat);
                if (pcm.Length > 0)
                {
                    cb(pcm, pcm.Length);
                }
            };
            capture.StartRecording();
            _capture = capture;
        }
        catch
        {
            _capture = null;
        }
    }

    private void StopCaptureOnlyLocked()
    {
        if (_capture is not null)
        {
            try { _capture.StopRecording(); } catch { }
            try { _capture.Dispose(); } catch { }
            _capture = null;
        }
    }

    private void StopLocked()
    {
        StopCaptureOnlyLocked();
        _onPcmChunk = null;
        RestoreSpeakerMuteLocked();
    }

    private void ApplySpeakerMuteLocked(bool shouldMute)
    {
        try
        {
            using var enumerator = new MMDeviceEnumerator();
            using var device = enumerator.GetDefaultAudioEndpoint(DataFlow.Render, Role.Multimedia);
            if (shouldMute)
            {
                if (!_weMutedSpeaker)
                {
                    _previousMuteState = device.AudioEndpointVolume.Mute;
                    if (!_previousMuteState)
                    {
                        device.AudioEndpointVolume.Mute = true;
                        _weMutedSpeaker = true;
                    }
                }
            }
            else
            {
                RestoreSpeakerMuteLocked();
            }
        }
        catch
        {
            // Audio endpoint unavailable
        }
    }

    private void RestoreSpeakerMuteLocked()
    {
        if (!_weMutedSpeaker) return;
        _weMutedSpeaker = false;
        try
        {
            using var enumerator = new MMDeviceEnumerator();
            using var device = enumerator.GetDefaultAudioEndpoint(DataFlow.Render, Role.Multimedia);
            device.AudioEndpointVolume.Mute = _previousMuteState;
        }
        catch { }
    }

    private static byte[] ConvertTo48kStereoPcm16(byte[] src, int count, WaveFormat fmt)
    {
        // Fast path: standard Windows WASAPI IEEE Float 32-bit 48kHz stereo
        if (fmt.Encoding == WaveFormatEncoding.IeeeFloat && fmt.BitsPerSample == 32 && fmt.SampleRate == 48000 && fmt.Channels >= 2)
        {
            int frameBytes = fmt.Channels * 4;
            int frames = count / frameBytes;
            var outBuf = new byte[frames * 4];
            for (int f = 0; f < frames; f++)
            {
                int off = f * frameBytes;
                float l = BitConverter.ToSingle(src, off);
                float r = BitConverter.ToSingle(src, off + 4);
                short sl = (short)Math.Clamp((int)(l * 32767f), short.MinValue, short.MaxValue);
                short sr = (short)Math.Clamp((int)(r * 32767f), short.MinValue, short.MaxValue);
                int outOff = f * 4;
                outBuf[outOff] = (byte)(sl & 0xFF);
                outBuf[outOff + 1] = (byte)((sl >> 8) & 0xFF);
                outBuf[outOff + 2] = (byte)(sr & 0xFF);
                outBuf[outOff + 3] = (byte)((sr >> 8) & 0xFF);
            }
            return outBuf;
        }

        // General fallback via NAudio MediaFoundationResampler / WaveFormatConversionStream
        try
        {
            using var raw = new RawSourceWaveStream(src, 0, count, fmt);
            var target = new WaveFormat(48000, 16, 2);
            using var resampler = new MediaFoundationResampler(raw, target) { ResamplerQuality = 30 };
            using var ms = new MemoryStream(count);
            var tmp = new byte[4096];
            int read;
            while ((read = resampler.Read(tmp, 0, tmp.Length)) > 0)
            {
                ms.Write(tmp, 0, read);
            }
            return ms.ToArray();
        }
        catch
        {
            return Array.Empty<byte>();
        }
    }
}
