// Offscreen Metal workload for the end of a reflection tree. Run with
// swiftc -O LeafPass.swift -o LeafPass && ./LeafPass
// Synthetic fragment work isolates attachment traffic. No display, game, or audio.
import Foundation
import Metal

guard let device = MTLCreateSystemDefaultDevice(), let queue = device.makeCommandQueue() else {
  exit(1)
}
let w = 1920
let h = 1080
let lib = try device.makeLibrary(
  source: """
    #include <metal_stdlib>
    using namespace metal;
    vertex float4 vertexMain(uint v [[vertex_id]], constant float &z [[buffer(0)]]) {
        return float4(v == 1 ? 3.0 : -1.0, v == 2 ? 3.0 : -1.0, z, 1.0);
    }
    fragment half4 opaque(float4 p [[position]]) {
        uint2 i = uint2(p.xy);
        if ((i.x + i.y) % 17 == 0) discard_fragment();
        return half4(half(i.x & 127u)/17.h,half(i.y & 31u)/13.h,0.25h,1.h);
    }
    fragment half4 translucent(float4 p [[position]]) {
        uint2 i = uint2(p.xy);
        if ((i.x ^ i.y) % 3 == 0) discard_fragment();
        return half4(0.2h,0.7h,half(i.x & 31u)/23.h,0.25h);
    }
    """, options: nil)
func pipeline(_ blend: Bool) throws -> MTLRenderPipelineState {
  let p = MTLRenderPipelineDescriptor()
  p.vertexFunction = lib.makeFunction(name: "vertexMain")
  p.fragmentFunction = lib.makeFunction(name: blend ? "translucent" : "opaque")
  let color = p.colorAttachments[0]!
  color.pixelFormat = .rgba16Float
  color.isBlendingEnabled = blend
  color.sourceRGBBlendFactor = .sourceAlpha
  color.destinationRGBBlendFactor = .oneMinusSourceAlpha
  color.destinationAlphaBlendFactor = .oneMinusSourceAlpha
  p.depthAttachmentPixelFormat = .depth32Float
  return try device.makeRenderPipelineState(descriptor: p)
}
func target(_ type: MTLPixelFormat) -> MTLTexture {
  let desc = MTLTextureDescriptor.texture2DDescriptor(
    pixelFormat: type, width: w, height: h, mipmapped: false)
  desc.storageMode = .private
  desc.usage = [.renderTarget, .shaderRead]
  return device.makeTexture(descriptor: desc)!
}
let color = target(.rgba16Float)
let depth = target(.depth32Float)
let solid = try pipeline(false)
let alpha = try pipeline(true)
let test = MTLDepthStencilDescriptor()
test.depthCompareFunction = .greaterEqual
test.isDepthWriteEnabled = true
let write = device.makeDepthStencilState(descriptor: test)!
test.isDepthWriteEnabled = false
let read = device.makeDepthStencilState(descriptor: test)!
let data = device.makeBuffer(length: w * h * 12, options: .storageModeShared)!
func run(_ split: Bool, _ box: MTLScissorRect, _ count: Int) throws -> (Double, Data?) {
  let commands = queue.makeCommandBuffer()!
  func begin(_ clear: Bool) -> MTLRenderCommandEncoder {
    let p = MTLRenderPassDescriptor()
    let c = p.colorAttachments[0]!
    c.texture = color
    c.loadAction = clear ? .clear : .load
    c.storeAction = .store
    c.clearColor = MTLClearColorMake(0.0, 0.25, 0.5, 1)
    p.depthAttachment.texture = depth
    p.depthAttachment.loadAction = clear ? .clear : .load
    p.depthAttachment.storeAction = .store
    p.depthAttachment.clearDepth = 0
    let enc = commands.makeRenderCommandEncoder(descriptor: p)!
    enc.setScissorRect(box)
    return enc
  }
  for i in 0..<count {
    var e = begin(true)
    func draw(_ z: Float) {
      var value = z
      e.setVertexBytes(&value, length: 4, index: 0)
      e.drawPrimitives(type: .triangle, vertexStart: 0, vertexCount: 3)
    }
    e.setRenderPipelineState(solid)
    e.setDepthStencilState(write)
    draw(0.49 + Float(i % 4) * 0.01)
    if split {
      e.endEncoding()
      e = begin(false)
    }
    e.setRenderPipelineState(alpha)
    e.setDepthStencilState(read)
    draw(0.24)
    draw(0.75)
    e.endEncoding()
  }
  if count == 1 {
    let copy = commands.makeBlitCommandEncoder()!
    for (t, bytes, offset) in [(color, 8, 0), (depth, 4, w * h * 8)] {
      copy.copy(
        from: t, sourceSlice: 0, sourceLevel: 0, sourceOrigin: MTLOrigin(),
        sourceSize: MTLSize(width: w, height: h, depth: 1),
        to: data, destinationOffset: offset, destinationBytesPerRow: bytes * w,
        destinationBytesPerImage: w * h * bytes)
    }
    copy.endEncoding()
  }
  commands.commit()
  commands.waitUntilCompleted()
  if let error = commands.error { throw error }
  return (
    (commands.gpuEndTime - commands.gpuStartTime) * 1e6 / Double(count),
    count == 1 ? Data(bytes: data.contents(), count: w * h * 12) : nil
  )
}
print("Offscreen", device.name, w, h)
for box in [
  MTLScissorRect(x: 197, y: 159, width: 187, height: 103),
  MTLScissorRect(x: 663, y: 205, width: 713, height: 541),
  MTLScissorRect(x: 0, y: 0, width: w, height: h),
] {
  let a = try run(true, box, 1).1!
  let b = try run(false, box, 1).1!
  guard a == b else {
    print("mismatches", zip(a, b).filter { $0 != $1 }.count)
    exit(2)
  }
  let occupied = a.withUnsafeBytes { raw in
    raw.bindMemory(to: Float.self).suffix(w * h).filter { $0 > 0 }.count
  }
  precondition(occupied > box.width * box.height * 90 / 100 && occupied < box.width * box.height)
  var before = [Double]()
  var after = [Double]()
  for trial in -4..<24 {
    for split in (trial % 2 == 0 ? [true, false] : [false, true]) {
      let t = try run(split, box, 32).0
      if trial < 0 { continue }
      if split { before.append(t) } else { after.append(t) }
    }
  }
  func mid(_ s: [Double]) -> Double {
    let t = s.sorted()
    return (t[11] + t[12]) * 0.5
  }
  print(
    "LEAF", box.width, box.height, "pixels", w * h, "depth", occupied, "split_us", mid(before),
    "merged_us", mid(after))
}
