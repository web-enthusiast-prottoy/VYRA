// Build alongside mac/Server.swift and mac/Input.swift. No capture or input.
import Foundation
import CoreGraphics
import CoreImage

@main struct Bridge {
    static func main() throws {
        let image = CIImage(color: CIColor(red: 0.04, green: 0.67, blue: 0.46))
            .cropped(to: CGRect(x: 0,y: 0,width: 800,height: 500))
        let jpeg = CIContext(options: [.useSoftwareRenderer:true]).jpegRepresentation(of:image,
                colorSpace: CGColorSpaceCreateDeviceRGB())!
        let server = try Server(code:"13572468",viewer:Data(contentsOf:URL(fileURLWithPath:"mac/viewer.html")),
                                display:0,size:CGSize(width:800,height:500))
        server.publish(jpeg)
        server.start(onReady:{ print("Serving a synthetic JPEG for 3 minutes.") },
                     onError:{print($0);exit(1)})
        RunLoop.main.run(until: Date().addingTimeInterval(180))
        server.stop()
    }
}
