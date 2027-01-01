import Foundation
import AppKit
import AVFoundation
import CoreVideo

let size = CGSize(width: 1280, height: 720)
let fps: Int32 = 24
let root = URL(fileURLWithPath: FileManager.default.currentDirectoryPath)
let output = root.appendingPathComponent("docs/marketing/frame-editor-preview.mp4")
if FileManager.default.fileExists(atPath: output.path) { try FileManager.default.removeItem(at: output) }
let writer = try AVAssetWriter(outputURL: output, fileType: .mp4)
let input = AVAssetWriterInput(mediaType: .video, outputSettings: [AVVideoCodecKey: AVVideoCodecType.h264, AVVideoWidthKey: Int(size.width), AVVideoHeightKey: Int(size.height), AVVideoCompressionPropertiesKey: [AVVideoAverageBitRateKey: 2_500_000]])
input.expectsMediaDataInRealTime = false
let adaptor = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: input, sourcePixelBufferAttributes: [kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA, kCVPixelBufferWidthKey as String: Int(size.width), kCVPixelBufferHeightKey as String: Int(size.height)])
writer.add(input); guard writer.startWriting() else { fatalError("Writer failed: \(String(describing:writer.error))") }; writer.startSession(atSourceTime: .zero)
func color(_ r: CGFloat,_ g: CGFloat,_ b: CGFloat) -> NSColor { NSColor(srgbRed:r,green:g,blue:b,alpha:1) }
let white = color(0.96,0.97,1), lilac=color(0.77,0.66,1), muted=color(0.64,0.72,0.86)
func text(_ value:String,_ x:CGFloat,_ y:CGFloat,_ pt:CGFloat,_ weight:NSFont.Weight,_ ink:NSColor) {
    (value as NSString).draw(at: CGPoint(x:x,y:y), withAttributes:[.font:NSFont.systemFont(ofSize:pt,weight:weight),.foregroundColor:ink])
}
func screenshot(_ name:String,_ ctx:CGContext,_ box:CGRect) {
    let url=root.appendingPathComponent("docs/screenshots/\(name).png")
    guard let image=NSImage(contentsOf:url), let cg=image.cgImage(forProposedRect:nil,context:nil,hints:nil) else { fatalError("Missing screenshot") }
    let ratio=min(box.width/CGFloat(cg.width),box.height/CGFloat(cg.height));let w=CGFloat(cg.width)*ratio,h=CGFloat(cg.height)*ratio
    let rect=CGRect(x:box.midX-w/2,y:box.midY-h/2,width:w,height:h)
    ctx.setFillColor(color(0.30,0.23,0.51).cgColor);ctx.fill(rect.insetBy(dx:-2,dy:-2));ctx.draw(cg,in:rect)
}
func slide(title:String,subtitle:String,asset:String?,closing:Bool=false)->CVPixelBuffer {
    var ptr:CVPixelBuffer?;CVPixelBufferCreate(kCFAllocatorDefault,Int(size.width),Int(size.height),kCVPixelFormatType_32BGRA,[kCVPixelBufferCGImageCompatibilityKey:true,kCVPixelBufferCGBitmapContextCompatibilityKey:true] as CFDictionary,&ptr)
    guard let buffer=ptr else { fatalError("Pixel buffer allocation failed") };CVPixelBufferLockBaseAddress(buffer,[]);defer{CVPixelBufferUnlockBaseAddress(buffer,[])}
    let ctx=CGContext(data:CVPixelBufferGetBaseAddress(buffer),width:Int(size.width),height:Int(size.height),bitsPerComponent:8,bytesPerRow:CVPixelBufferGetBytesPerRow(buffer),space:CGColorSpaceCreateDeviceRGB(),bitmapInfo:CGImageAlphaInfo.premultipliedFirst.rawValue|CGBitmapInfo.byteOrder32Little.rawValue)!
    let gradient=CGGradient(colorsSpace:CGColorSpaceCreateDeviceRGB(),colors:[color(0.08,0.13,0.24).cgColor,color(0.16,0.08,0.31).cgColor] as CFArray,locations:[0,1])!
    ctx.drawLinearGradient(gradient,start:CGPoint(x:0,y:0),end:CGPoint(x:1280,y:720),options:[])
    NSGraphicsContext.saveGraphicsState();NSGraphicsContext.current=NSGraphicsContext(cgContext:ctx,flipped:false)
    if let asset=asset {
        text("FRAME EDITOR  /  FRAMEDEV",54,661,20,.bold,lilac)
        text(title,54,594,44,.bold,white);text(subtitle,56,558,23,.regular,muted)
        screenshot(asset,ctx,CGRect(x:55,y:70,width:1170,height:475))
        text("Actual application screenshot · published 1.0.5",56,28,17,.medium,muted)
    } else {
        text("FRAMEDEV  /  FRAME EDITOR",70,625,24,.bold,lilac)
        text(title,70,392,66,.bold,white)
        text(subtitle,73,330,28,.regular,muted)
        text(closing ? "github.com/frame-dev/Frame-Editor" : "WINDOWS  ·  MACOS  ·  LINUX",73,207,27,.semibold,lilac)
        text(closing ? "Download the latest stable release. Native bundles include Java." : "A cross-platform, extensible code editor.",73,154,22,.regular,white)
    }
    NSGraphicsContext.restoreGraphicsState();return buffer
}
let slides:[(String,String,String?,Int,Bool)] = [
    ("Your code. Your workspace.","A native desktop editor built by FrameDev",nil,5,false),
    ("A workspace that fits your code","Project explorer, search, navigation and stacked tools","editor-workbench-dark",7,false),
    ("Write with context","Completion suggestions and Java project tools","editor-completion",6,false),
    ("See your work as you type","Side-by-side Markdown preview and configurable themes","editor-markdown-light",7,false),
    ("Try Frame Editor.","Open the project, download a native bundle, and start coding.",nil,5,true)
]
var frame:Int64=0
for item in slides {
    let buffer=slide(title:item.0,subtitle:item.1,asset:item.2,closing:item.4)
    for _ in 0..<(item.3*Int(fps)) {
        while !input.isReadyForMoreMediaData { if writer.status == .failed { fatalError("Encoder failed") };Thread.sleep(forTimeInterval:0.01) }
        guard adaptor.append(buffer,withPresentationTime:CMTime(value:frame,timescale:fps)) else { fatalError("Append failed") };frame+=1
    }
}
input.markAsFinished();let done=DispatchSemaphore(value:0);writer.finishWriting{done.signal()};done.wait();guard writer.status == .completed else {fatalError("Export failed: \(String(describing:writer.error))")};print("Exported \(frame/Int64(fps)) seconds, \(output.path)")
