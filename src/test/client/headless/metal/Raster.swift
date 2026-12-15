import Foundation
import Metal
import simd

guard let device = MTLCreateSystemDefaultDevice(), let queue = device.makeCommandQueue() else { exit(2) }
let root = URL(fileURLWithPath: CommandLine.arguments[1])
let full = CommandLine.arguments.contains("--large")
let w = full ? 2560 : 512
let h = full ? 1382 : 384
typealias F = SIMD4<Float>
let identity = matrix_identity_float4x4
struct Dynamic {
    var model, texture: simd_float4x4
    var color, offset: F
}
struct Portal {
    var clip = F.zero
    var size = F(Float(w), Float(h), 0, 0)
    var depth = F(1, 0, 0, 0)
}
func makePipeline(_ mode: String) throws -> MTLRenderPipelineState {
    func build(_ suffix: String) throws -> MTLFunction {
        let path = root.appendingPathComponent(mode + "." + suffix + ".metal")
        let src = try String(contentsOf: path, encoding: .utf8)
        let opt = MTLCompileOptions()
        opt.languageVersion = .version3_0
        return try device.makeLibrary(source: src, options: opt).makeFunction(name: "main0")!
    }
    let desc = MTLRenderPipelineDescriptor()
    desc.vertexFunction = try build("vs")
    desc.fragmentFunction = try build("fs")
    desc.colorAttachments[0].pixelFormat = .rgba16Float
    desc.depthAttachmentPixelFormat = .depth32Float
    let format = MTLVertexDescriptor()
    format.attributes[0].format = .float3
    format.attributes[0].offset = 0
    format.attributes[0].bufferIndex = 29
    if mode == "history" {
        format.attributes[1].format = .float2
        format.attributes[1].bufferIndex = 28
        format.layouts[28].stride = 8
    }
    format.layouts[29].stride = 12
    desc.vertexDescriptor = format
    return try device.makeRenderPipelineState(descriptor: desc)
}
func texture(_ fmt: MTLPixelFormat, _ usage: MTLTextureUsage) -> MTLTexture {
    let td = MTLTextureDescriptor.texture2DDescriptor(pixelFormat: fmt, width: w, height: h, mipmapped: false)
    td.usage = usage
    td.storageMode = fmt == .depth32Float ? .private : .shared
    return device.makeTexture(descriptor: td)!
}
// Every source texel identifies its own screen coordinates. Fresh portals must preserve
// them exactly even at steep angles. The synthetic depth includes the zero sky sentinel.
let scene = texture(.rgba16Float, .shaderRead)
let viewDepth = texture(.r32Float, .shaderRead)
let owners = texture(.r32Float, .shaderRead)
let depth = texture(.r32Float, .shaderRead)
let dest = texture(.rgba16Float, .renderTarget)
let target = texture(.depth32Float, .renderTarget)
let sampler = device.makeSamplerState(descriptor: MTLSamplerDescriptor())!
let region = MTLRegionMake2D(0, 0, w, h)
var color = [SIMD4<Float16>](repeating: .zero, count: w * h)
var depths = [Float](repeating: 0, count: w * h)
for i in 0..<(w * h) {
    // Keep integer coordinates exact in RGBA16F beyond x=2048.
    let x = i % w, y = i / w
    color[i] = SIMD4<Float16>(Float16(x % 2048), Float16(y), Float16(2 * (x / 2048) + (x + y) % 2), 1)
    depths[i] = Float((i * 137) % 1024) / 1024
}
scene.replace(region: region, mipmapLevel: 0, withBytes: color, bytesPerRow: w * 8)
depth.replace(region: region, mipmapLevel: 0, withBytes: depths, bytesPerRow: w * 4)
viewDepth.replace(region: region, mipmapLevel: 0, withBytes: depths.map { 1 - $0 }, bytesPerRow: w * 4)
let vertices: [Float] = [-1, -1, 0, 1, -1, 0, 1, 1, 0, -1, 1, 0]
let indices: [UInt16] = [0, 1, 2, 0, 2, 3]
let index = device.makeBuffer(bytes: indices, length: 12, options: .storageModeShared)!
let desc = MTLDepthStencilDescriptor()
desc.depthCompareFunction = .always
desc.isDepthWriteEnabled = true
let depthState = device.makeDepthStencilState(descriptor: desc)!
let direct = try makePipeline("direct")
let regular = try makePipeline("composite")
let history = try makePipeline("history")
let corners: [Float] = [0, 0, 1, 0, 1, 1, 0, 1]
let linear = MTLSamplerDescriptor()
linear.minFilter = .linear
linear.magFilter = .linear
let historySampler = device.makeSamplerState(descriptor: linear)!
let motion = try makePipeline("motion")
let restore = try makePipeline("depth")
let layer = try makePipeline("layer")
let publish = try makePipeline("publish")
let readback = device.makeBuffer(length: w * h * 4, options: .storageModeShared)!
var result = [SIMD4<Float16>](repeating: .zero, count: w * h)
func render(_ mode: String, _ model: simd_float4x4, _ map: simd_float4x4, _ aligned: Bool, _ repeats: Int = 1,
            viewport: MTLViewport? = nil) throws
    -> Double
{
    var projection = identity
    var portal = Portal()
    var dyn = Dynamic(model: model, texture: map, color: F(1, 1, 1, 0), offset:
        F(aligned ? 1 : 0, Float(viewport?.width ?? Double(w)), Float(viewport?.height ?? Double(h)), 0))
    let cb = queue.makeCommandBuffer()!
    let pass = MTLRenderPassDescriptor()
    let attachment = pass.colorAttachments[0]!
    attachment.texture = dest
    attachment.loadAction = .clear
    attachment.storeAction = .store
    attachment.clearColor = MTLClearColorMake(-1, -1, -1, 0)
    pass.depthAttachment.texture = target
    pass.depthAttachment.loadAction = .clear
    pass.depthAttachment.storeAction = .store
    pass.depthAttachment.clearDepth = 0
    let enc = cb.makeRenderCommandEncoder(descriptor: pass)!
    if let viewport { enc.setViewport(viewport) }
    enc.setDepthStencilState(depthState)
    enc.setVertexBytes(vertices, length: 48, index: 29)
    enc.setVertexBytes(&projection, length: 64, index: 0)
    enc.setVertexBytes(&dyn, length: 160, index: 1)
    enc.setVertexBytes(&portal, length: 48, index: 2)
    func sample(_ texture: MTLTexture, _ slot: Int) {
        enc.setFragmentTexture(texture, index: slot)
        enc.setFragmentSamplerState(sampler, index: slot)
    }
    switch mode {
    case "layer", "publish":
        enc.setRenderPipelineState(mode == "layer" ? layer : publish)
        sample(mode == "layer" ? scene : depth, 0)
        sample(mode == "layer" ? depth : owners, 1)
        if mode == "publish" { sample(viewDepth, 2) }
    case "history":
        enc.setRenderPipelineState(history)
        enc.setVertexBytes(corners, length: 32, index: 28)
        enc.setVertexBytes(&dyn, length: 160, index: 0)
        enc.setVertexBytes(&projection, length: 64, index: 1)
        enc.setFragmentTexture(scene, index: 0)
        enc.setFragmentSamplerState(historySampler, index: 0)
    case "direct":
        enc.setRenderPipelineState(direct)
        enc.setFragmentBytes(&dyn, length: 160, index: 0)
        enc.setFragmentBytes(&portal, length: 48, index: 3)
        sample(scene, 2)
        sample(depth, 1)
    case "depth":
        enc.setRenderPipelineState(restore)
        enc.setFragmentBytes(&portal, length: 48, index: 1)
        enc.setFragmentBytes(&dyn, length: 160, index: 2)
        sample(depth, 0)
        sample(owners, 3)
    case "motion":
        enc.setRenderPipelineState(motion)
        enc.setFragmentBytes(&dyn.texture, length: 64, index: 2)
        enc.setFragmentBytes(&portal, length: 48, index: 3)
        sample(scene, 0)
        sample(depth, 1)
    default:
        enc.setRenderPipelineState(regular)
        enc.setFragmentBytes(&portal, length: 48, index: 1)
        sample(scene, 0)
    }
    for _ in 0..<repeats {
        enc.drawIndexedPrimitives(
            type: .triangle, indexCount: 6, indexType: .uint16, indexBuffer: index, indexBufferOffset: 0)
    }
    enc.endEncoding()
    if repeats == 1 {
        let blit = cb.makeBlitCommandEncoder()!
        blit.copy(
            from: target, sourceSlice: 0, sourceLevel: 0, sourceOrigin: MTLOrigin(),
            sourceSize: MTLSize(width: w, height: h, depth: 1), to: readback, destinationOffset: 0,
            destinationBytesPerRow: w * 4, destinationBytesPerImage: w * h * 4)
        blit.endEncoding()
    }
    cb.commit()
    cb.waitUntilCompleted()
    if let error = cb.error { throw error }
    if repeats == 1 {
        result.withUnsafeMutableBytes { ptr in
            dest.getBytes(ptr.baseAddress!, bytesPerRow: w * 8, from: region, mipmapLevel: 0)
        }
    }
    return (cb.gpuEndTime - cb.gpuStartTime) * 1e6 / Double(repeats)
}
func panel(_ sx: Float, _ sy: Float, _ k: Float, _ l: Float, _ roll: Float) -> simd_float4x4 {
    let a = cos(roll)
    let b = sin(roll)
    return simd_float4x4(
        columns: (F(sx * a, sx * b, 0, k), F(-sy * b, sy * a, 0, l), F(0, 0, 1, 0), F(.zero, .zero, 0.12, 1)))
}
// Front-facing, tilted, almost edge-on, reflected, crossing the eye plane, and very narrow.
let cases = [
    panel(0.8, 0.7, 0, 0, 0),
    panel(0.6, 0.55, 0.51, -0.11, 0.42),
    panel(0.03, 0.7, 0.86, 0, 1.02),
    panel(-0.45, 0.66, -0.8, 0.27, -0.6),
    panel(0.64, 0.7, 1.4, 0.16, 0.11),
    panel(0.005, 0.75, 0.53, 0, 0.75),
]
var different = 0
var total = 0
var errors = 0
// Metal TAA draws the world into a subrectangle of a larger allocation. Portal captures
// still span their own textures. Alternate scales without resizing or discarding them.
func checkViewport(_ vw: Int, _ vh: Int) throws {
    let vp = MTLViewport(originX: 0, originY: 0, width: Double(vw), height: Double(vh), znear: 0, zfar: 1)
    var wrong = 0, sampled = 0, badDepth = 0
    let z = readback.contents().assumingMemoryBound(to: Float.self)
    // A nearest sample exactly on a texel boundary may use either neighbour.
    func matches(_ coord: Int, _ pixel: Int, _ visible: Int, _ allocated: Int) -> Bool {
        let source = (Double(pixel) + 0.5) * Double(allocated) / Double(visible)
        return abs(Double(coord) + 0.5 - source) < 0.501
    }
    for mode in ["direct", "layer"] {
        for model in mode == "direct" ? cases : [identity] {
            _ = try render(mode, model, identity, true, viewport: vp)
            var ownership = [Float](repeating: 0, count: w * h)
            var expected = ownership
            var covered = 0
            for i in result.indices where result[i].x >= 0 {
                let x = i % w, y = i / w
                let sample = result[i]
                covered += 1
                let sx = Int(sample.x) + (sample.z >= 2 ? 2048 : 0), sy = Int(sample.y)
                if x >= vw || y >= vh || !matches(sx, x, vw, w) || !matches(sy, y, vh, h) { wrong += 1 }
                let src = sy * w + sx
                if mode == "direct" {
                    let encoded = -0.25 - 1.5 * sqrt(sqrt(depths[src]))
                    if abs(Float(sample.w) - encoded) > 0.001 { badDepth += 1 }
                } else if z[i] != depths[src] { badDepth += 1 }
                ownership[i] = z[i]
                if i % 7 == 0 { ownership[i] += 0.003 }
                else { expected[i] = mode == "direct" ? depths[src] : 1 - depths[src] }
            }
            if covered == 0 { badDepth += 1 }
            sampled += covered
            owners.replace(region: region, mipmapLevel: 0, withBytes: ownership, bytesPerRow: w * 4)
            _ = try render(mode == "direct" ? "depth" : "publish", model, identity, true, viewport: vp)
            for i in result.indices where abs(z[i] - expected[i]) > 0.000002 { badDepth += 1 }
        }
    }
    print("viewport", vw, vh, sampled, "samples", wrong, "wrong UV", badDepth, "wrong depth")
    total += sampled
    different += wrong
    errors += badDepth
}
if full {
    try checkViewport(1920, 1037)
    try checkViewport(w, h)
    print(total, "drawn", different, "sampling errors", errors, "depth or reference errors")
    exit(errors == 0 && different == 0 ? 0 : 1)
}
for (vw, vh) in [(384, 288), (435, 326), (343, 257), (302, 227), (256, 192), (512, 384)] {
    try checkViewport(vw, vh)
}
for (id, m) in cases.enumerated() {
    _ = try render("regular", m, identity, true)
    let reference = result
    let z = Array(UnsafeBufferPointer(start: readback.contents().assumingMemoryBound(to: Float.self), count: w * h))
    var map = identity
    map.columns.2.z = 0.7
    map.columns.3.z = 0.1
    _ = try render("direct", m, map, true)
    let actualZ = readback.contents().assumingMemoryBound(to: Float.self)
    var wrong = 0
    var drawn = 0
    for i in reference.indices {
        if z[i] != actualZ[i] { errors += 1 }
        if reference[i].x < 0 { continue }
        if reference[i] != color[i] { errors += 1 }
        let sceneZ = depths[i] == 0 ? Float(0) : (depths[i] * 0.7 + 0.1)
        let encoded = -0.25 - 1.5 * sqrt(sqrt(sceneZ))
        if !(abs(Float(result[i].w) - encoded) <= 0.001) { errors += 1 }
        drawn += 1
        if result[i].x != reference[i].x || result[i].y != reference[i].y { wrong += 1 }
    }
    // Transparent geometry can claim a sample after the portal composite.
    var ownership = z
    for i in ownership.indices where i % 7 == 0 { ownership[i] += 0.003 }
    owners.replace(region: region, mipmapLevel: 0, withBytes: ownership, bytesPerRow: w * 4)
    _ = try render("depth", m, map, true)
    for i in reference.indices {
        let sceneZ: Float = (reference[i].x < 0 || depths[i] == 0 || i % 7 == 0) ? 0 : depths[i] * 0.7 + 0.1
        if !(abs(actualZ[i] - sceneZ) <= 0.000002) { errors += 1 }
    }
    _ = try render("motion", m, map, true)
    for i in reference.indices where reference[i].x >= 0 {
        let sceneZ: Float = depths[i] == 0 ? 0 : depths[i] * 0.7 + 0.1
        let decoded = (-Float(result[i].w) - 2) / 32768
        if !(abs(sceneZ - decoded) <= 0.0005) { errors += 1 }
    }
    if drawn == 0 { errors += 1 }
    print("panel", id, drawn, "samples", wrong, "different")
    different += wrong
    total += drawn
}
// Stencil replay uses a linear sampler and explicit UV vertices. A stationary camera
// must preserve the exact edges and high-frequency detail of the original screen.
for (id, m) in cases.enumerated() {
    _ = try render("history", m, m, true)
    var wrong = 0
    var drawn = 0
    for i in result.indices where result[i].x >= 0 {
        if result[i] != color[i] { wrong += 1 }
        drawn += 1
    }
    if drawn == 0 { errors += 1 }
    print("history", id, drawn, "samples", wrong, "different")
    different += wrong
    total += drawn
}
// Render an actual coverage mask first. A zero outside the aperture represents
// the home world, or a different view sharing this target. Check both filters.
for (id, m) in cases.enumerated() {
    var samples = 0
    var leaked = 0
    for step in 0..<48 {
        let angle = Float(step) * .pi / 8
        var map = identity
        map.columns.3.x = 2 * cos(angle) * 0.78 / Float(w)
        map.columns.3.y = 2 * sin(angle) * 0.78 / Float(h)
        if step >= 16 {
            let scale: Float = step >= 32 ? 1.41 : 0.86
            map.columns.0.x = scale * cos(angle * 0.04)
            map.columns.1.y = map.columns.0.x
            map.columns.0.y = scale * sin(angle * 0.04)
            map.columns.1.x = -map.columns.0.y
            map.columns.0.w = 0.03 * cos(angle)
            map.columns.1.w = 0.03 * sin(angle)
        }
        let previous = map.inverse
        let old = previous * m
        scene.replace(region: region, mipmapLevel: 0, withBytes: color, bytesPerRow: w * 8)
        _ = try render("regular", old, identity, true)
        let mask = result.map { SIMD4<Float16>(repeating: $0.x < 0 ? 0 : 1) }
        scene.replace(region: region, mipmapLevel: 0, withBytes: mask, bytesPerRow: w * 8)
        for mode in ["direct", "history"] {
            _ = try render(mode, m, mode == "direct" ? map : old, false)
            for i in result.indices where result[i].x >= 0 {
                let x = (Float(i % w) + 0.5) * 2 / Float(w) - 1
                let y = (Float(i / w) + 0.5) * 2 / Float(h) - 1
                let ray = previous * F(x, y, 0, 1)
                // Rays outside the previous screen are rejected by the CPU coverage test.
                if max(abs(ray.x), abs(ray.y)) >= ray.w * 0.99 { continue }
                samples += 1
                if result[i].x != 1 { leaked += 1 }
            }
        }
    }
    if samples == 0 { errors += 1 }
    print("mask", id, samples, "samples", leaked, "outside")
    total += samples
    different += leaked
}
scene.replace(region: region, mipmapLevel: 0, withBytes: color, bytesPerRow: w * 8)
// Reuse a shifted capture. Exclude the deliberate inset around its edge.
for shift in [-4, -1, 1, 7] {
    var transform = identity
    transform.columns.3.x = 2 * Float(shift) / Float(w)
    _ = try render("direct", cases[0], transform, false)
    for y in 64..<(h - 64) {
        for x in 64..<(w - 64) {
            let got = result[y * w + x]
            if got.x != Float16(x - shift) || got.y != Float16(y) { errors += 1 }
        }
    }
}
print(total, "drawn", different, "sampling errors", errors, "depth or reference errors")
for mode in ["regular", "direct", "history"] {
    var times = [Double]()
    for j in 0..<18 {
        let elapsed = try render(mode, cases[0], mode == "history" ? cases[0] : identity, true, 128)
        if j >= 4 { times.append(elapsed) }
    }
    print(mode, times.sorted()[times.count / 2], "us/draw")
}
if errors > 0 || different > 0 { exit(1) }
