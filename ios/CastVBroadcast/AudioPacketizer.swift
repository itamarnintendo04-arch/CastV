import AudioToolbox
import CoreMedia
import Foundation

/// Converts ReplayKit app-audio sample buffers (int16/int32/float, either endianness,
/// interleaved or not) into the receiver's packet format:
/// [0x02][channels u8][sampleRate u32 LE][int16 LE interleaved samples].
enum AudioPacketizer {
    static func packet(from sampleBuffer: CMSampleBuffer) -> Data? {
        guard let format = CMSampleBufferGetFormatDescription(sampleBuffer),
              let asbdPtr = CMAudioFormatDescriptionGetStreamBasicDescription(format) else { return nil }
        let asbd = asbdPtr.pointee
        guard asbd.mFormatID == kAudioFormatLinearPCM else { return nil }
        let frames = CMSampleBufferGetNumSamples(sampleBuffer)
        let channels = Int(asbd.mChannelsPerFrame)
        guard frames > 0, channels > 0, channels <= 8 else { return nil }

        let isFloat = asbd.mFormatFlags & kAudioFormatFlagIsFloat != 0
        let isBigEndian = asbd.mFormatFlags & kAudioFormatFlagIsBigEndian != 0
        let nonInterleaved = asbd.mFormatFlags & kAudioFormatFlagIsNonInterleaved != 0
        let bits = Int(asbd.mBitsPerChannel)

        let abl = AudioBufferList.allocate(maximumBuffers: channels)
        defer { free(abl.unsafeMutablePointer) }
        var blockBuffer: CMBlockBuffer?
        let status = CMSampleBufferGetAudioBufferListWithRetainedBlockBuffer(
            sampleBuffer,
            bufferListSizeNeededOut: nil,
            bufferListOut: abl.unsafeMutablePointer,
            bufferListSize: AudioBufferList.sizeInBytes(maximumBuffers: channels),
            blockBufferAllocator: nil,
            blockBufferMemoryAllocator: nil,
            flags: kCMSampleBufferFlag_AudioBufferList_Assure16ByteAlignment,
            blockBufferOut: &blockBuffer
        )
        guard status == noErr else { return nil }

        let outChannels = min(channels, 2)
        var samples = [Int16](repeating: 0, count: frames * outChannels)

        for c in 0..<outChannels {
            let bufferIndex = nonInterleaved ? c : 0
            guard bufferIndex < abl.count, let base = abl[bufferIndex].mData else { continue }
            let stride = nonInterleaved ? 1 : channels
            let offset = nonInterleaved ? 0 : c
            let capacity = Int(abl[bufferIndex].mDataByteSize) / max(1, bits / 8)
            for i in 0..<frames {
                let idx = i * stride + offset
                guard idx < capacity else { break }
                let value: Int16
                if isFloat && bits == 32 {
                    var raw = base.assumingMemoryBound(to: UInt32.self)[idx]
                    if isBigEndian { raw = UInt32(bigEndian: raw) }
                    let f = max(-1, min(1, Float(bitPattern: raw)))
                    value = Int16(f * 32767)
                } else if bits == 16 {
                    let v = base.assumingMemoryBound(to: Int16.self)[idx]
                    value = isBigEndian ? Int16(bigEndian: v) : v
                } else if bits == 32 {
                    let v = base.assumingMemoryBound(to: Int32.self)[idx]
                    value = Int16(truncatingIfNeeded: (isBigEndian ? Int32(bigEndian: v) : v) >> 16)
                } else {
                    value = 0
                }
                samples[i * outChannels + c] = value.littleEndian
            }
        }

        var out = Data(capacity: 6 + samples.count * 2)
        out.append(Packet.audio)
        out.append(UInt8(outChannels))
        var rate = UInt32(asbd.mSampleRate).littleEndian
        withUnsafeBytes(of: &rate) { out.append(contentsOf: $0) }
        samples.withUnsafeBytes { out.append(contentsOf: $0) }
        return out
    }
}
