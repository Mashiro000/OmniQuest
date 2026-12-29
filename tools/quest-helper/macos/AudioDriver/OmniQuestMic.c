// OmniQuestMic.c — Lightweight macOS CoreAudio AudioServerPlugIn virtual loopback microphone.
// Exposes "OmniQuest 头显麦克风" (48 kHz stereo Float32) so OmniQuest 小帮手 can feed
// Quest 3 microphone audio directly into macOS as a native system microphone with zero
// third-party drivers.

#include <CoreAudio/AudioHardware.h>
#include <CoreAudio/AudioServerPlugIn.h>
#include <CoreFoundation/CoreFoundation.h>
#include <mach/mach_time.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#define kPlugIn_FactoryUUID    CFUUIDGetConstantUUIDWithBytes(NULL, 0x7F, 0x5C, 0x9B, 0x2A, 0x6E, 0x1D, 0x4C, 0x8A, 0x9B, 0x3E, 0x2D, 0x4F, 0x8A, 0x1C, 0x5E, 0x90)
#define kDevice_Name           "OmniQuest 头显麦克风"
#define kDevice_Manufacturer   "OmniQuest"
#define kDevice_UID            "com.mashiro.omniquest.mic.device"
#define kDevice_ModelUID       "com.mashiro.omniquest.mic.model"

enum {
    kObjectID_PlugIn        = kAudioObjectPlugInObject,
    kObjectID_Device        = 2,
    kObjectID_Stream_Input  = 3,
    kObjectID_Stream_Output = 4
};

#define kSampleRate        48000.0
#define kNumChannels       2
#define kRingFrames        65536
#define kZeroStampPeriod   16384

static AudioServerPlugInHostRef gHost = NULL;
static pthread_mutex_t gStateMutex = PTHREAD_MUTEX_INITIALIZER;
static UInt32 gIOClientCount = 0;
static Float64 gHostTicksPerFrame = 0.0;
static UInt64 gAnchorHostTime = 0;
static UInt64 gNumberTimeStamps = 0;
static atomic_uint_fast32_t gRefCount = 1;

static float gRingBuffer[kRingFrames * kNumChannels];
static _Atomic int64_t gLastWrittenSampleTime = -1000000;

static void UpdateHostTicksPerFrame(void) {
    struct mach_timebase_info tb;
    mach_timebase_info(&tb);
    Float64 hostClockFreq = (Float64)tb.denom / (Float64)tb.numer * 1000000000.0;
    gHostTicksPerFrame = hostClockFreq / kSampleRate;
}

static AudioStreamBasicDescription MakeStreamFormat(void) {
    AudioStreamBasicDescription f;
    memset(&f, 0, sizeof(f));
    f.mSampleRate = kSampleRate;
    f.mFormatID = kAudioFormatLinearPCM;
    f.mFormatFlags = kAudioFormatFlagIsFloat | kAudioFormatFlagsNativeEndian | kAudioFormatFlagIsPacked;
    f.mBytesPerPacket = sizeof(float) * kNumChannels;
    f.mFramesPerPacket = 1;
    f.mBytesPerFrame = sizeof(float) * kNumChannels;
    f.mChannelsPerFrame = kNumChannels;
    f.mBitsPerChannel = 32;
    return f;
}

static AudioStreamRangedDescription MakeStreamRangedFormat(void) {
    AudioStreamRangedDescription r;
    r.mFormat = MakeStreamFormat();
    r.mSampleRateRange.mMinimum = kSampleRate;
    r.mSampleRateRange.mMaximum = kSampleRate;
    return r;
}

// Forward declarations
static HRESULT OQ_QueryInterface(void* inDriver, REFIID inUUID, LPVOID* outInterface);
static ULONG   OQ_AddRef(void* inDriver);
static ULONG   OQ_Release(void* inDriver);
static OSStatus OQ_Initialize(AudioServerPlugInDriverRef inDriver, AudioServerPlugInHostRef inHost);
static OSStatus OQ_CreateDevice(AudioServerPlugInDriverRef inDriver, CFDictionaryRef inDescription, const AudioServerPlugInClientInfo* inClientInfo, AudioObjectID* outDeviceObjectID);
static OSStatus OQ_DestroyDevice(AudioServerPlugInDriverRef inDriver, AudioObjectID inDeviceObjectID);
static OSStatus OQ_AddDeviceClient(AudioServerPlugInDriverRef inDriver, AudioObjectID inDeviceObjectID, const AudioServerPlugInClientInfo* inClientInfo);
static OSStatus OQ_RemoveDeviceClient(AudioServerPlugInDriverRef inDriver, AudioObjectID inDeviceObjectID, const AudioServerPlugInClientInfo* inClientInfo);
static OSStatus OQ_PerformDeviceConfigurationChange(AudioServerPlugInDriverRef inDriver, AudioObjectID inDeviceObjectID, UInt64 inChangeAction, void* inChangeInfo);
static OSStatus OQ_AbortDeviceConfigurationChange(AudioServerPlugInDriverRef inDriver, AudioObjectID inDeviceObjectID, UInt64 inChangeAction, void* inChangeInfo);
static Boolean  OQ_HasProperty(AudioServerPlugInDriverRef inDriver, AudioObjectID inObjectID, pid_t inClientProcessID, const AudioObjectPropertyAddress* inAddress);
static OSStatus OQ_IsPropertySettable(AudioServerPlugInDriverRef inDriver, AudioObjectID inObjectID, pid_t inClientProcessID, const AudioObjectPropertyAddress* inAddress, Boolean* outIsSettable);
static OSStatus OQ_GetPropertyDataSize(AudioServerPlugInDriverRef inDriver, AudioObjectID inObjectID, pid_t inClientProcessID, const AudioObjectPropertyAddress* inAddress, UInt32 inQualifierDataSize, const void* inQualifierData, UInt32* outDataSize);
static OSStatus OQ_GetPropertyData(AudioServerPlugInDriverRef inDriver, AudioObjectID inObjectID, pid_t inClientProcessID, const AudioObjectPropertyAddress* inAddress, UInt32 inQualifierDataSize, const void* inQualifierData, UInt32 inDataSize, UInt32* outDataSize, void* outData);
static OSStatus OQ_SetPropertyData(AudioServerPlugInDriverRef inDriver, AudioObjectID inObjectID, pid_t inClientProcessID, const AudioObjectPropertyAddress* inAddress, UInt32 inQualifierDataSize, const void* inQualifierData, UInt32 inDataSize, const void* inData);
static OSStatus OQ_StartIO(AudioServerPlugInDriverRef inDriver, AudioObjectID inDeviceObjectID, UInt32 inClientID);
static OSStatus OQ_StopIO(AudioServerPlugInDriverRef inDriver, AudioObjectID inDeviceObjectID, UInt32 inClientID);
static OSStatus OQ_GetZeroTimeStamp(AudioServerPlugInDriverRef inDriver, AudioObjectID inDeviceObjectID, UInt32 inClientID, Float64* outSampleTime, UInt64* outHostTime, UInt64* outSeed);
static OSStatus OQ_WillDoIOOperation(AudioServerPlugInDriverRef inDriver, AudioObjectID inDeviceObjectID, UInt32 inClientID, UInt32 inOperationID, Boolean* outWillDo, Boolean* outWillDoInPlace);
static OSStatus OQ_BeginIOOperation(AudioServerPlugInDriverRef inDriver, AudioObjectID inDeviceObjectID, UInt32 inClientID, UInt32 inOperationID, UInt32 inIOBufferFrameSize, const AudioServerPlugInIOCycleInfo* inIOCycleInfo);
static OSStatus OQ_DoIOOperation(AudioServerPlugInDriverRef inDriver, AudioObjectID inDeviceObjectID, AudioObjectID inStreamObjectID, UInt32 inClientID, UInt32 inOperationID, UInt32 inIOBufferFrameSize, const AudioServerPlugInIOCycleInfo* inIOCycleInfo, void* ioMainBuffer, void* ioSecondaryBuffer);
static OSStatus OQ_EndIOOperation(AudioServerPlugInDriverRef inDriver, AudioObjectID inDeviceObjectID, UInt32 inClientID, UInt32 inOperationID, UInt32 inIOBufferFrameSize, const AudioServerPlugInIOCycleInfo* inIOCycleInfo);

static AudioServerPlugInDriverInterface gDriverInterface = {
    NULL,
    OQ_QueryInterface,
    OQ_AddRef,
    OQ_Release,
    OQ_Initialize,
    OQ_CreateDevice,
    OQ_DestroyDevice,
    OQ_AddDeviceClient,
    OQ_RemoveDeviceClient,
    OQ_PerformDeviceConfigurationChange,
    OQ_AbortDeviceConfigurationChange,
    OQ_HasProperty,
    OQ_IsPropertySettable,
    OQ_GetPropertyDataSize,
    OQ_GetPropertyData,
    OQ_SetPropertyData,
    OQ_StartIO,
    OQ_StopIO,
    OQ_GetZeroTimeStamp,
    OQ_WillDoIOOperation,
    OQ_BeginIOOperation,
    OQ_DoIOOperation,
    OQ_EndIOOperation
};

static AudioServerPlugInDriverInterface* gDriverInterfacePtr = &gDriverInterface;
static AudioServerPlugInDriverRef gDriverRef = &gDriverInterfacePtr;

void* OmniQuestMic_Create(CFAllocatorRef inAllocator, CFUUIDRef inRequestedTypeUUID) {
    (void)inAllocator;
    if (CFEqual(inRequestedTypeUUID, kAudioServerPlugInTypeUUID)) {
        return gDriverRef;
    }
    return NULL;
}

static HRESULT OQ_QueryInterface(void* inDriver, REFIID inUUID, LPVOID* outInterface) {
    (void)inDriver;
    CFUUIDRef requested = CFUUIDCreateFromUUIDBytes(NULL, inUUID);
    if (CFEqual(requested, IUnknownUUID) || CFEqual(requested, kAudioServerPlugInDriverInterfaceUUID)) {
        CFRelease(requested);
        atomic_fetch_add(&gRefCount, 1);
        *outInterface = gDriverRef;
        return kAudioHardwareNoError;
    }
    CFRelease(requested);
    *outInterface = NULL;
    return E_NOINTERFACE;
}

static ULONG OQ_AddRef(void* inDriver) {
    (void)inDriver;
    return (ULONG)(atomic_fetch_add(&gRefCount, 1) + 1);
}

static ULONG OQ_Release(void* inDriver) {
    (void)inDriver;
    uint32_t prev = atomic_fetch_sub(&gRefCount, 1);
    return prev > 0 ? (ULONG)(prev - 1) : 0;
}

static OSStatus OQ_Initialize(AudioServerPlugInDriverRef inDriver, AudioServerPlugInHostRef inHost) {
    (void)inDriver;
    gHost = inHost;
    UpdateHostTicksPerFrame();
    memset(gRingBuffer, 0, sizeof(gRingBuffer));
    return kAudioHardwareNoError;
}

static OSStatus OQ_CreateDevice(AudioServerPlugInDriverRef inDriver, CFDictionaryRef inDescription, const AudioServerPlugInClientInfo* inClientInfo, AudioObjectID* outDeviceObjectID) {
    (void)inDriver; (void)inDescription; (void)inClientInfo; (void)outDeviceObjectID;
    return kAudioHardwareUnsupportedOperationError;
}

static OSStatus OQ_DestroyDevice(AudioServerPlugInDriverRef inDriver, AudioObjectID inDeviceObjectID) {
    (void)inDriver; (void)inDeviceObjectID;
    return kAudioHardwareUnsupportedOperationError;
}

static OSStatus OQ_AddDeviceClient(AudioServerPlugInDriverRef inDriver, AudioObjectID inDeviceObjectID, const AudioServerPlugInClientInfo* inClientInfo) {
    (void)inDriver; (void)inDeviceObjectID; (void)inClientInfo;
    return kAudioHardwareNoError;
}

static OSStatus OQ_RemoveDeviceClient(AudioServerPlugInDriverRef inDriver, AudioObjectID inDeviceObjectID, const AudioServerPlugInClientInfo* inClientInfo) {
    (void)inDriver; (void)inDeviceObjectID; (void)inClientInfo;
    return kAudioHardwareNoError;
}

static OSStatus OQ_PerformDeviceConfigurationChange(AudioServerPlugInDriverRef inDriver, AudioObjectID inDeviceObjectID, UInt64 inChangeAction, void* inChangeInfo) {
    (void)inDriver; (void)inDeviceObjectID; (void)inChangeAction; (void)inChangeInfo;
    return kAudioHardwareNoError;
}

static OSStatus OQ_AbortDeviceConfigurationChange(AudioServerPlugInDriverRef inDriver, AudioObjectID inDeviceObjectID, UInt64 inChangeAction, void* inChangeInfo) {
    (void)inDriver; (void)inDeviceObjectID; (void)inChangeAction; (void)inChangeInfo;
    return kAudioHardwareNoError;
}

// ============================================================================
// Properties
// ============================================================================

static Boolean OQ_HasProperty(AudioServerPlugInDriverRef inDriver, AudioObjectID inObjectID, pid_t inClientProcessID, const AudioObjectPropertyAddress* inAddress) {
    (void)inDriver; (void)inClientProcessID;
    if (inObjectID == kObjectID_PlugIn) {
        switch (inAddress->mSelector) {
            case kAudioObjectPropertyBaseClass:
            case kAudioObjectPropertyClass:
            case kAudioObjectPropertyOwner:
            case kAudioObjectPropertyManufacturer:
            case kAudioObjectPropertyOwnedObjects:
            case kAudioPlugInPropertyDeviceList:
            case kAudioPlugInPropertyTranslateUIDToDevice:
            case kAudioPlugInPropertyResourceBundle:
                return true;
            default:
                return false;
        }
    }
    if (inObjectID == kObjectID_Device) {
        switch (inAddress->mSelector) {
            case kAudioObjectPropertyBaseClass:
            case kAudioObjectPropertyClass:
            case kAudioObjectPropertyOwner:
            case kAudioObjectPropertyName:
            case kAudioObjectPropertyManufacturer:
            case kAudioObjectPropertyOwnedObjects:
            case kAudioDevicePropertyDeviceUID:
            case kAudioDevicePropertyModelUID:
            case kAudioDevicePropertyTransportType:
            case kAudioDevicePropertyRelatedDevices:
            case kAudioDevicePropertyClockDomain:
            case kAudioDevicePropertyDeviceIsAlive:
            case kAudioDevicePropertyDeviceIsRunning:
            case kAudioDevicePropertyDeviceCanBeDefaultDevice:
            case kAudioDevicePropertyDeviceCanBeDefaultSystemDevice:
            case kAudioDevicePropertyLatency:
            case kAudioDevicePropertyStreams:
            case kAudioObjectPropertyControlList:
            case kAudioDevicePropertySafetyOffset:
            case kAudioDevicePropertyNominalSampleRate:
            case kAudioDevicePropertyAvailableNominalSampleRates:
            case kAudioDevicePropertyIsHidden:
            case kAudioDevicePropertyZeroTimeStampPeriod:
            case kAudioDevicePropertyStreamConfiguration:
            case kAudioDevicePropertyPreferredChannelsForStereo:
            case kAudioDevicePropertyPreferredChannelLayout:
                return true;
            default:
                return false;
        }
    }
    if (inObjectID == kObjectID_Stream_Input || inObjectID == kObjectID_Stream_Output) {
        switch (inAddress->mSelector) {
            case kAudioObjectPropertyBaseClass:
            case kAudioObjectPropertyClass:
            case kAudioObjectPropertyOwner:
            case kAudioStreamPropertyIsActive:
            case kAudioStreamPropertyDirection:
            case kAudioStreamPropertyTerminalType:
            case kAudioStreamPropertyStartingChannel:
            case kAudioStreamPropertyLatency:
            case kAudioStreamPropertyVirtualFormat:
            case kAudioStreamPropertyPhysicalFormat:
            case kAudioStreamPropertyAvailableVirtualFormats:
            case kAudioStreamPropertyAvailablePhysicalFormats:
                return true;
            default:
                return false;
        }
    }
    return false;
}

static OSStatus OQ_IsPropertySettable(AudioServerPlugInDriverRef inDriver, AudioObjectID inObjectID, pid_t inClientProcessID, const AudioObjectPropertyAddress* inAddress, Boolean* outIsSettable) {
    (void)inDriver; (void)inObjectID; (void)inClientProcessID; (void)inAddress;
    *outIsSettable = false;
    return kAudioHardwareNoError;
}

static OSStatus OQ_GetPropertyDataSize(AudioServerPlugInDriverRef inDriver, AudioObjectID inObjectID, pid_t inClientProcessID, const AudioObjectPropertyAddress* inAddress, UInt32 inQualifierDataSize, const void* inQualifierData, UInt32* outDataSize) {
    (void)inDriver; (void)inClientProcessID; (void)inQualifierDataSize; (void)inQualifierData;
    *outDataSize = 0;

    if (inObjectID == kObjectID_PlugIn) {
        switch (inAddress->mSelector) {
            case kAudioObjectPropertyBaseClass:
            case kAudioObjectPropertyClass:
                *outDataSize = sizeof(AudioClassID); return kAudioHardwareNoError;
            case kAudioObjectPropertyOwner:
            case kAudioPlugInPropertyTranslateUIDToDevice:
                *outDataSize = sizeof(AudioObjectID); return kAudioHardwareNoError;
            case kAudioObjectPropertyManufacturer:
            case kAudioPlugInPropertyResourceBundle:
                *outDataSize = sizeof(CFStringRef); return kAudioHardwareNoError;
            case kAudioObjectPropertyOwnedObjects:
            case kAudioPlugInPropertyDeviceList:
                *outDataSize = sizeof(AudioObjectID); return kAudioHardwareNoError;
            default:
                return kAudioHardwareUnknownPropertyError;
        }
    }

    if (inObjectID == kObjectID_Device) {
        switch (inAddress->mSelector) {
            case kAudioObjectPropertyBaseClass:
            case kAudioObjectPropertyClass:
                *outDataSize = sizeof(AudioClassID); return kAudioHardwareNoError;
            case kAudioObjectPropertyOwner:
            case kAudioDevicePropertyRelatedDevices:
                *outDataSize = sizeof(AudioObjectID); return kAudioHardwareNoError;
            case kAudioObjectPropertyName:
            case kAudioObjectPropertyManufacturer:
            case kAudioDevicePropertyDeviceUID:
            case kAudioDevicePropertyModelUID:
                *outDataSize = sizeof(CFStringRef); return kAudioHardwareNoError;
            case kAudioObjectPropertyOwnedObjects:
            case kAudioDevicePropertyStreams:
                if (inAddress->mScope == kAudioObjectPropertyScopeInput || inAddress->mScope == kAudioObjectPropertyScopeOutput) {
                    *outDataSize = sizeof(AudioObjectID);
                } else {
                    *outDataSize = 2 * sizeof(AudioObjectID);
                }
                return kAudioHardwareNoError;
            case kAudioObjectPropertyControlList:
                *outDataSize = 0; return kAudioHardwareNoError;
            case kAudioDevicePropertyTransportType:
            case kAudioDevicePropertyClockDomain:
            case kAudioDevicePropertyDeviceIsAlive:
            case kAudioDevicePropertyDeviceIsRunning:
            case kAudioDevicePropertyDeviceCanBeDefaultDevice:
            case kAudioDevicePropertyDeviceCanBeDefaultSystemDevice:
            case kAudioDevicePropertyLatency:
            case kAudioDevicePropertySafetyOffset:
            case kAudioDevicePropertyIsHidden:
            case kAudioDevicePropertyZeroTimeStampPeriod:
                *outDataSize = sizeof(UInt32); return kAudioHardwareNoError;
            case kAudioDevicePropertyNominalSampleRate:
                *outDataSize = sizeof(Float64); return kAudioHardwareNoError;
            case kAudioDevicePropertyAvailableNominalSampleRates:
                *outDataSize = sizeof(AudioValueRange); return kAudioHardwareNoError;
            case kAudioDevicePropertyStreamConfiguration:
                *outDataSize = (UInt32)(offsetof(AudioBufferList, mBuffers) + sizeof(AudioBuffer));
                return kAudioHardwareNoError;
            case kAudioDevicePropertyPreferredChannelsForStereo:
                *outDataSize = 2 * sizeof(UInt32); return kAudioHardwareNoError;
            case kAudioDevicePropertyPreferredChannelLayout:
                *outDataSize = (UInt32)(offsetof(AudioChannelLayout, mChannelDescriptions) + kNumChannels * sizeof(AudioChannelDescription));
                return kAudioHardwareNoError;
            default:
                return kAudioHardwareUnknownPropertyError;
        }
    }

    if (inObjectID == kObjectID_Stream_Input || inObjectID == kObjectID_Stream_Output) {
        switch (inAddress->mSelector) {
            case kAudioObjectPropertyBaseClass:
            case kAudioObjectPropertyClass:
                *outDataSize = sizeof(AudioClassID); return kAudioHardwareNoError;
            case kAudioObjectPropertyOwner:
                *outDataSize = sizeof(AudioObjectID); return kAudioHardwareNoError;
            case kAudioStreamPropertyIsActive:
            case kAudioStreamPropertyDirection:
            case kAudioStreamPropertyTerminalType:
            case kAudioStreamPropertyStartingChannel:
            case kAudioStreamPropertyLatency:
                *outDataSize = sizeof(UInt32); return kAudioHardwareNoError;
            case kAudioStreamPropertyVirtualFormat:
            case kAudioStreamPropertyPhysicalFormat:
                *outDataSize = sizeof(AudioStreamBasicDescription); return kAudioHardwareNoError;
            case kAudioStreamPropertyAvailableVirtualFormats:
            case kAudioStreamPropertyAvailablePhysicalFormats:
                *outDataSize = sizeof(AudioStreamRangedDescription); return kAudioHardwareNoError;
            default:
                return kAudioHardwareUnknownPropertyError;
        }
    }
    return kAudioHardwareBadObjectError;
}

static OSStatus OQ_GetPropertyData(AudioServerPlugInDriverRef inDriver, AudioObjectID inObjectID, pid_t inClientProcessID, const AudioObjectPropertyAddress* inAddress, UInt32 inQualifierDataSize, const void* inQualifierData, UInt32 inDataSize, UInt32* outDataSize, void* outData) {
    (void)inDriver; (void)inClientProcessID;
    if (inObjectID == kObjectID_PlugIn) {
        switch (inAddress->mSelector) {
            case kAudioObjectPropertyBaseClass:
                *((AudioClassID*)outData) = kAudioObjectClassID; *outDataSize = sizeof(AudioClassID); return kAudioHardwareNoError;
            case kAudioObjectPropertyClass:
                *((AudioClassID*)outData) = kAudioPlugInClassID; *outDataSize = sizeof(AudioClassID); return kAudioHardwareNoError;
            case kAudioObjectPropertyOwner:
                *((AudioObjectID*)outData) = kAudioObjectUnknown; *outDataSize = sizeof(AudioObjectID); return kAudioHardwareNoError;
            case kAudioObjectPropertyManufacturer:
                *((CFStringRef*)outData) = CFSTR(kDevice_Manufacturer); *outDataSize = sizeof(CFStringRef); return kAudioHardwareNoError;
            case kAudioPlugInPropertyResourceBundle:
                *((CFStringRef*)outData) = CFSTR(""); *outDataSize = sizeof(CFStringRef); return kAudioHardwareNoError;
            case kAudioObjectPropertyOwnedObjects:
            case kAudioPlugInPropertyDeviceList:
                *((AudioObjectID*)outData) = kObjectID_Device; *outDataSize = sizeof(AudioObjectID); return kAudioHardwareNoError;
            case kAudioPlugInPropertyTranslateUIDToDevice: {
                if (inQualifierDataSize < sizeof(CFStringRef) || inQualifierData == NULL) return kAudioHardwareBadPropertySizeError;
                CFStringRef uid = *((CFStringRef*)inQualifierData);
                *((AudioObjectID*)outData) = (uid && CFEqual(uid, CFSTR(kDevice_UID))) ? kObjectID_Device : kAudioObjectUnknown;
                *outDataSize = sizeof(AudioObjectID);
                return kAudioHardwareNoError;
            }
            default:
                return kAudioHardwareUnknownPropertyError;
        }
    }

    if (inObjectID == kObjectID_Device) {
        switch (inAddress->mSelector) {
            case kAudioObjectPropertyBaseClass:
                *((AudioClassID*)outData) = kAudioObjectClassID; *outDataSize = sizeof(AudioClassID); return kAudioHardwareNoError;
            case kAudioObjectPropertyClass:
                *((AudioClassID*)outData) = kAudioDeviceClassID; *outDataSize = sizeof(AudioClassID); return kAudioHardwareNoError;
            case kAudioObjectPropertyOwner:
                *((AudioObjectID*)outData) = kObjectID_PlugIn; *outDataSize = sizeof(AudioObjectID); return kAudioHardwareNoError;
            case kAudioObjectPropertyName:
                *((CFStringRef*)outData) = CFSTR(kDevice_Name); *outDataSize = sizeof(CFStringRef); return kAudioHardwareNoError;
            case kAudioObjectPropertyManufacturer:
                *((CFStringRef*)outData) = CFSTR(kDevice_Manufacturer); *outDataSize = sizeof(CFStringRef); return kAudioHardwareNoError;
            case kAudioDevicePropertyDeviceUID:
                *((CFStringRef*)outData) = CFSTR(kDevice_UID); *outDataSize = sizeof(CFStringRef); return kAudioHardwareNoError;
            case kAudioDevicePropertyModelUID:
                *((CFStringRef*)outData) = CFSTR(kDevice_ModelUID); *outDataSize = sizeof(CFStringRef); return kAudioHardwareNoError;
            case kAudioDevicePropertyTransportType:
                *((UInt32*)outData) = kAudioDeviceTransportTypeVirtual; *outDataSize = sizeof(UInt32); return kAudioHardwareNoError;
            case kAudioDevicePropertyRelatedDevices:
                *((AudioObjectID*)outData) = kObjectID_Device; *outDataSize = sizeof(AudioObjectID); return kAudioHardwareNoError;
            case kAudioDevicePropertyClockDomain:
                *((UInt32*)outData) = 0; *outDataSize = sizeof(UInt32); return kAudioHardwareNoError;
            case kAudioDevicePropertyDeviceIsAlive:
                *((UInt32*)outData) = 1; *outDataSize = sizeof(UInt32); return kAudioHardwareNoError;
            case kAudioDevicePropertyDeviceIsRunning:
                pthread_mutex_lock(&gStateMutex);
                *((UInt32*)outData) = (gIOClientCount > 0) ? 1 : 0;
                pthread_mutex_unlock(&gStateMutex);
                *outDataSize = sizeof(UInt32);
                return kAudioHardwareNoError;
            case kAudioDevicePropertyDeviceCanBeDefaultDevice:
                // Allow as default INPUT mic, but NOT default system speaker output
                *((UInt32*)outData) = (inAddress->mScope == kAudioObjectPropertyScopeInput) ? 1 : 0;
                *outDataSize = sizeof(UInt32);
                return kAudioHardwareNoError;
            case kAudioDevicePropertyDeviceCanBeDefaultSystemDevice:
                *((UInt32*)outData) = 0; *outDataSize = sizeof(UInt32); return kAudioHardwareNoError;
            case kAudioDevicePropertyLatency:
            case kAudioDevicePropertySafetyOffset:
            case kAudioDevicePropertyIsHidden:
                *((UInt32*)outData) = 0; *outDataSize = sizeof(UInt32); return kAudioHardwareNoError;
            case kAudioDevicePropertyZeroTimeStampPeriod:
                *((UInt32*)outData) = kZeroStampPeriod; *outDataSize = sizeof(UInt32); return kAudioHardwareNoError;
            case kAudioObjectPropertyOwnedObjects:
            case kAudioDevicePropertyStreams: {
                AudioObjectID* list = (AudioObjectID*)outData;
                if (inAddress->mScope == kAudioObjectPropertyScopeInput) {
                    list[0] = kObjectID_Stream_Input; *outDataSize = sizeof(AudioObjectID);
                } else if (inAddress->mScope == kAudioObjectPropertyScopeOutput) {
                    list[0] = kObjectID_Stream_Output; *outDataSize = sizeof(AudioObjectID);
                } else {
                    if (inDataSize >= 2 * sizeof(AudioObjectID)) {
                        list[0] = kObjectID_Stream_Input;
                        list[1] = kObjectID_Stream_Output;
                        *outDataSize = 2 * sizeof(AudioObjectID);
                    } else {
                        list[0] = kObjectID_Stream_Input;
                        *outDataSize = sizeof(AudioObjectID);
                    }
                }
                return kAudioHardwareNoError;
            }
            case kAudioObjectPropertyControlList:
                *outDataSize = 0; return kAudioHardwareNoError;
            case kAudioDevicePropertyNominalSampleRate:
                *((Float64*)outData) = kSampleRate; *outDataSize = sizeof(Float64); return kAudioHardwareNoError;
            case kAudioDevicePropertyAvailableNominalSampleRates: {
                AudioValueRange* r = (AudioValueRange*)outData;
                r->mMinimum = kSampleRate; r->mMaximum = kSampleRate;
                *outDataSize = sizeof(AudioValueRange);
                return kAudioHardwareNoError;
            }
            case kAudioDevicePropertyStreamConfiguration: {
                AudioBufferList* abl = (AudioBufferList*)outData;
                abl->mNumberBuffers = 1;
                abl->mBuffers[0].mNumberChannels = kNumChannels;
                abl->mBuffers[0].mDataByteSize = 0;
                abl->mBuffers[0].mData = NULL;
                *outDataSize = (UInt32)(offsetof(AudioBufferList, mBuffers) + sizeof(AudioBuffer));
                return kAudioHardwareNoError;
            }
            case kAudioDevicePropertyPreferredChannelsForStereo: {
                UInt32* ch = (UInt32*)outData;
                ch[0] = 1; ch[1] = 2;
                *outDataSize = 2 * sizeof(UInt32);
                return kAudioHardwareNoError;
            }
            case kAudioDevicePropertyPreferredChannelLayout: {
                AudioChannelLayout* acl = (AudioChannelLayout*)outData;
                memset(acl, 0, inDataSize);
                acl->mChannelLayoutTag = kAudioChannelLayoutTag_UseChannelDescriptions;
                acl->mNumberChannelDescriptions = kNumChannels;
                acl->mChannelDescriptions[0].mChannelLabel = kAudioChannelLabel_Left;
                acl->mChannelDescriptions[1].mChannelLabel = kAudioChannelLabel_Right;
                *outDataSize = (UInt32)(offsetof(AudioChannelLayout, mChannelDescriptions) + kNumChannels * sizeof(AudioChannelDescription));
                return kAudioHardwareNoError;
            }
            default:
                return kAudioHardwareUnknownPropertyError;
        }
    }

    if (inObjectID == kObjectID_Stream_Input || inObjectID == kObjectID_Stream_Output) {
        Boolean isInput = (inObjectID == kObjectID_Stream_Input);
        switch (inAddress->mSelector) {
            case kAudioObjectPropertyBaseClass:
                *((AudioClassID*)outData) = kAudioObjectClassID; *outDataSize = sizeof(AudioClassID); return kAudioHardwareNoError;
            case kAudioObjectPropertyClass:
                *((AudioClassID*)outData) = kAudioStreamClassID; *outDataSize = sizeof(AudioClassID); return kAudioHardwareNoError;
            case kAudioObjectPropertyOwner:
                *((AudioObjectID*)outData) = kObjectID_Device; *outDataSize = sizeof(AudioObjectID); return kAudioHardwareNoError;
            case kAudioStreamPropertyIsActive:
                *((UInt32*)outData) = 1; *outDataSize = sizeof(UInt32); return kAudioHardwareNoError;
            case kAudioStreamPropertyDirection:
                *((UInt32*)outData) = isInput ? 1 : 0; *outDataSize = sizeof(UInt32); return kAudioHardwareNoError;
            case kAudioStreamPropertyTerminalType:
                *((UInt32*)outData) = isInput ? kAudioStreamTerminalTypeMicrophone : kAudioStreamTerminalTypeSpeaker;
                *outDataSize = sizeof(UInt32);
                return kAudioHardwareNoError;
            case kAudioStreamPropertyStartingChannel:
                *((UInt32*)outData) = 1; *outDataSize = sizeof(UInt32); return kAudioHardwareNoError;
            case kAudioStreamPropertyLatency:
                *((UInt32*)outData) = 0; *outDataSize = sizeof(UInt32); return kAudioHardwareNoError;
            case kAudioStreamPropertyVirtualFormat:
            case kAudioStreamPropertyPhysicalFormat:
                *((AudioStreamBasicDescription*)outData) = MakeStreamFormat();
                *outDataSize = sizeof(AudioStreamBasicDescription);
                return kAudioHardwareNoError;
            case kAudioStreamPropertyAvailableVirtualFormats:
            case kAudioStreamPropertyAvailablePhysicalFormats:
                *((AudioStreamRangedDescription*)outData) = MakeStreamRangedFormat();
                *outDataSize = sizeof(AudioStreamRangedDescription);
                return kAudioHardwareNoError;
            default:
                return kAudioHardwareUnknownPropertyError;
        }
    }
    return kAudioHardwareBadObjectError;
}

static OSStatus OQ_SetPropertyData(AudioServerPlugInDriverRef inDriver, AudioObjectID inObjectID, pid_t inClientProcessID, const AudioObjectPropertyAddress* inAddress, UInt32 inQualifierDataSize, const void* inQualifierData, UInt32 inDataSize, const void* inData) {
    (void)inDriver; (void)inObjectID; (void)inClientProcessID; (void)inAddress;
    (void)inQualifierDataSize; (void)inQualifierData; (void)inDataSize; (void)inData;
    return kAudioHardwareUnsupportedOperationError;
}

// ============================================================================
// IO Operations (Real-time Loopback Ring Buffer)
// ============================================================================

static OSStatus OQ_StartIO(AudioServerPlugInDriverRef inDriver, AudioObjectID inDeviceObjectID, UInt32 inClientID) {
    (void)inDriver; (void)inDeviceObjectID; (void)inClientID;
    pthread_mutex_lock(&gStateMutex);
    if (gIOClientCount == 0) {
        gAnchorHostTime = mach_absolute_time();
        gNumberTimeStamps = 0;
        memset(gRingBuffer, 0, sizeof(gRingBuffer));
        atomic_store(&gLastWrittenSampleTime, -1000000);
    }
    gIOClientCount++;
    pthread_mutex_unlock(&gStateMutex);
    return kAudioHardwareNoError;
}

static OSStatus OQ_StopIO(AudioServerPlugInDriverRef inDriver, AudioObjectID inDeviceObjectID, UInt32 inClientID) {
    (void)inDriver; (void)inDeviceObjectID; (void)inClientID;
    pthread_mutex_lock(&gStateMutex);
    if (gIOClientCount > 0) {
        gIOClientCount--;
    }
    if (gIOClientCount == 0) {
        memset(gRingBuffer, 0, sizeof(gRingBuffer));
    }
    pthread_mutex_unlock(&gStateMutex);
    return kAudioHardwareNoError;
}

static OSStatus OQ_GetZeroTimeStamp(AudioServerPlugInDriverRef inDriver, AudioObjectID inDeviceObjectID, UInt32 inClientID, Float64* outSampleTime, UInt64* outHostTime, UInt64* outSeed) {
    (void)inDriver; (void)inDeviceObjectID; (void)inClientID;
    UInt64 now = mach_absolute_time();
    Float64 ticksPerRing = gHostTicksPerFrame * (Float64)kZeroStampPeriod;
    UInt64 elapsed = (now > gAnchorHostTime) ? (now - gAnchorHostTime) : 0;
    UInt64 periods = (UInt64)((Float64)elapsed / ticksPerRing);
    *outSampleTime = (Float64)(periods * kZeroStampPeriod);
    *outHostTime = gAnchorHostTime + (UInt64)((Float64)periods * ticksPerRing);
    *outSeed = 1;
    return kAudioHardwareNoError;
}

static OSStatus OQ_WillDoIOOperation(AudioServerPlugInDriverRef inDriver, AudioObjectID inDeviceObjectID, UInt32 inClientID, UInt32 inOperationID, Boolean* outWillDo, Boolean* outWillDoInPlace) {
    (void)inDriver; (void)inDeviceObjectID; (void)inClientID;
    if (inOperationID == kAudioServerPlugInIOOperationWriteMix || inOperationID == kAudioServerPlugInIOOperationReadInput) {
        *outWillDo = true;
        *outWillDoInPlace = true;
    } else {
        *outWillDo = false;
        *outWillDoInPlace = true;
    }
    return kAudioHardwareNoError;
}

static OSStatus OQ_BeginIOOperation(AudioServerPlugInDriverRef inDriver, AudioObjectID inDeviceObjectID, UInt32 inClientID, UInt32 inOperationID, UInt32 inIOBufferFrameSize, const AudioServerPlugInIOCycleInfo* inIOCycleInfo) {
    (void)inDriver; (void)inDeviceObjectID; (void)inClientID; (void)inOperationID; (void)inIOBufferFrameSize; (void)inIOCycleInfo;
    return kAudioHardwareNoError;
}

static OSStatus OQ_DoIOOperation(AudioServerPlugInDriverRef inDriver, AudioObjectID inDeviceObjectID, AudioObjectID inStreamObjectID, UInt32 inClientID, UInt32 inOperationID, UInt32 inIOBufferFrameSize, const AudioServerPlugInIOCycleInfo* inIOCycleInfo, void* ioMainBuffer, void* ioSecondaryBuffer) {
    (void)inDriver; (void)inDeviceObjectID; (void)inStreamObjectID; (void)inClientID; (void)ioSecondaryBuffer;
    float* buf = (float*)ioMainBuffer;
    if (!buf || inIOBufferFrameSize == 0) return kAudioHardwareNoError;

    if (inOperationID == kAudioServerPlugInIOOperationWriteMix) {
        int64_t sampleTime = (int64_t)inIOCycleInfo->mOutputTime.mSampleTime;
        uint32_t offset = (uint32_t)((uint64_t)sampleTime % kRingFrames);
        uint32_t firstPart = kRingFrames - offset;
        if (firstPart >= inIOBufferFrameSize) {
            memcpy(&gRingBuffer[offset * kNumChannels], buf, inIOBufferFrameSize * kNumChannels * sizeof(float));
        } else {
            memcpy(&gRingBuffer[offset * kNumChannels], buf, firstPart * kNumChannels * sizeof(float));
            uint32_t secondPart = inIOBufferFrameSize - firstPart;
            memcpy(&gRingBuffer[0], &buf[firstPart * kNumChannels], secondPart * kNumChannels * sizeof(float));
        }
        atomic_store(&gLastWrittenSampleTime, sampleTime + (int64_t)inIOBufferFrameSize);
    } else if (inOperationID == kAudioServerPlugInIOOperationReadInput) {
        int64_t sampleTime = (int64_t)inIOCycleInfo->mInputTime.mSampleTime;
        int64_t lastWrite = atomic_load(&gLastWrittenSampleTime);
        // Output silence if no recent audio was written within 400ms (19200 frames)
        if (sampleTime - lastWrite > 19200 || lastWrite - sampleTime > kRingFrames) {
            memset(buf, 0, inIOBufferFrameSize * kNumChannels * sizeof(float));
            return kAudioHardwareNoError;
        }
        uint32_t offset = (uint32_t)((uint64_t)sampleTime % kRingFrames);
        uint32_t firstPart = kRingFrames - offset;
        if (firstPart >= inIOBufferFrameSize) {
            memcpy(buf, &gRingBuffer[offset * kNumChannels], inIOBufferFrameSize * kNumChannels * sizeof(float));
        } else {
            memcpy(buf, &gRingBuffer[offset * kNumChannels], firstPart * kNumChannels * sizeof(float));
            uint32_t secondPart = inIOBufferFrameSize - firstPart;
            memcpy(&buf[firstPart * kNumChannels], &gRingBuffer[0], secondPart * kNumChannels * sizeof(float));
        }
    }
    return kAudioHardwareNoError;
}

static OSStatus OQ_EndIOOperation(AudioServerPlugInDriverRef inDriver, AudioObjectID inDeviceObjectID, UInt32 inClientID, UInt32 inOperationID, UInt32 inIOBufferFrameSize, const AudioServerPlugInIOCycleInfo* inIOCycleInfo) {
    (void)inDriver; (void)inDeviceObjectID; (void)inClientID; (void)inOperationID; (void)inIOBufferFrameSize; (void)inIOCycleInfo;
    return kAudioHardwareNoError;
}
