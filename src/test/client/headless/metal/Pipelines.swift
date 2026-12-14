import Foundation
import Metal

guard let device = MTLCreateSystemDefaultDevice() else { exit(2) }
print(device.name)
let root = URL(fileURLWithPath: CommandLine.arguments[1])
let options = MTLCompileOptions()
options.languageVersion = .version3_0

func build(_ shader: String, _ flags: String) throws -> MTLFunction {
    let source = try String(contentsOf: root.appendingPathComponent(shader + ".metal"), encoding: .utf8)
    let lib = try device.makeLibrary(source: flags + "\n" + source, options: options)
    if shader == "sky.fs" { try validateClouds(lib) }
    guard let fn = lib.makeFunction(name: "main0") else { exit(3) }
    return fn
}

func pipeline(_ vertex: MTLFunction, _ fragment: MTLFunction, _ sky: Bool) throws -> MTLRenderPipelineState {
    let desc = MTLRenderPipelineDescriptor()
    desc.vertexFunction = vertex
    desc.fragmentFunction = fragment
    desc.colorAttachments[0].pixelFormat = .rgba16Float
    desc.depthAttachmentPixelFormat = .depth32Float
    let format = MTLVertexDescriptor()
    let layout: [(MTLVertexFormat, Int)] =
        sky ? [(.float3, 0)] : [(.float3, 0), (.uchar4Normalized, 12), (.float2, 16), (.short2, 24)]
    for (i, (type, offset)) in layout.enumerated() {
        format.attributes[i].format = type
        format.attributes[i].offset = offset
        format.attributes[i].bufferIndex = 29
    }
    format.layouts[29].stride = sky ? 12 : 28
    desc.vertexDescriptor = format
    return try device.makeRenderPipelineState(descriptor: desc)
}

let hdr = "#define MCOPT_HDR\n"
let terrain = hdr + "#define MCOPT_SLOT_Portal 3\n#define MCOPT_SLOT_PortalShadow 4\n"
let sky =
    hdr
    + "#define MCOPT_SLOT_DynamicTransforms 1\n#define MCOPT_SLOT_Fog 2\n#define MCOPT_SLOT_Portal 5\n#define MCOPT_SLOT_CloudWeather 3\n#define MCOPT_SLOT_CloudNoise 4\n"
var successes = 0
var failures = 0
for isSky in [true, false] {
    do {
        let flags = isSky ? sky : terrain
        let vertex = try build(isSky ? "sky.vs" : "terrain.vs", flags)
        for shader
            in (isSky ? ["sky"] : ["solid", "solid_rgss", "cutout", "cutout_rgss", "translucent", "translucent_rgss"])
        {
            do {
                let fragment = try build(shader + ".fs", flags)
                let state = try pipeline(vertex, fragment, isSky)
                print("OK", shader, state.label ?? "")
                successes += 1
            } catch {
                print(shader, error.localizedDescription)
                failures += 1
            }
        }
    } catch {
        print("vertex", error.localizedDescription)
        failures += 1
    }
}
print(successes, "linked", failures, "failures")
if failures > 0 { exit(1) }

func validateClouds(_ lib: MTLLibrary) throws {
    guard let queue = device.makeCommandQueue() else { exit(2) }
    for label in ["noise", "weather"] {
        let size = label == "noise" ? 64 : 512
        let depth = label == "noise" ? size : 1
        let td = MTLTextureDescriptor()
        td.width = size
        td.height = size
        td.depth = depth
        td.textureType = depth > 1 ? .type3D : .type2D
        td.pixelFormat = .rgba8Unorm
        td.storageMode = .shared
        td.usage = [.shaderRead, .shaderWrite]
        let texture = device.makeTexture(descriptor: td)!
        let pipeline = try device.makeComputePipelineState(function: lib.makeFunction(name: "cloud_bake_" + label)!)
        do {
            let cb = queue.makeCommandBuffer()!
            let ce = cb.makeComputeCommandEncoder()!
            ce.setComputePipelineState(pipeline)
            ce.setTexture(texture, index: 0)
            ce.dispatchThreads(
                MTLSize(width: size, height: size, depth: depth),
                threadsPerThreadgroup: MTLSize(width: 8, height: 8, depth: 1))
            ce.endEncoding()
            cb.commit()
            cb.waitUntilCompleted()
            if let error = cb.error { throw error }

        }
        var bytes = Data(count: size * size * depth * 4)
        bytes.withUnsafeMutableBytes { p in
            texture.getBytes(
                p.baseAddress!, bytesPerRow: 4 * size, bytesPerImage: 4 * size * size,
                from: MTLRegionMake3D(0, 0, 0, size, size, depth), mipmapLevel: 0, slice: 0)
        }
        let cpu = try Data(contentsOf: root.appendingPathComponent(label + ".cpu"))
        var different = 0
        var worst = 0
        for i in bytes.indices {
            var packed = i
            if depth > 1 {
                // Java packs the 64 slices into an 8x8 atlas with a one-texel border.
                let z = i / (4 * size * size)
                let x = (i / 4) % size
                let y = (i / (4 * size)) % size
                let u = (z % 8) * (size + 2) + x + 1
                let v = (z / 8) * (size + 2) + y + 1
                packed = (v * (size + 2) * 8 + u) * 4 + i % 4
            }
            let delta = abs(Int(cpu[packed]) - Int(bytes[i]))
            if delta > 0 { different += 1 }
            worst = max(worst, delta)
        }
        print(label, different, "of", bytes.count, "channels differ, worst", worst)
        // Fast math can change rounding around a half-precision boundary.
        if worst > 1 || different > bytes.count / 1000 { failures += 1 }
    }

}
