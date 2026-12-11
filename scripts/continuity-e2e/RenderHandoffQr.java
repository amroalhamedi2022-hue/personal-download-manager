import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import com.google.zxing.qrcode.QRCodeWriter;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.Map;
import javax.imageio.ImageIO;

class RenderHandoffQr {
    public static void main(String[] args) throws Exception {
        var screenshot = ImageIO.read(new File(args[0]));
        int width = screenshot.getWidth();
        int height = screenshot.getHeight();
        var pixels = screenshot.getRGB(0, 0, width, height, null, 0, width);
        var reader = new QRCodeReader();
        var bitmap = new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(width, height, pixels)));
        String qr = reader.decode(bitmap, Map.of(DecodeHintType.TRY_HARDER, Boolean.TRUE)).getText();
        if (!qr.startsWith("HGQR2\nmove\n") && !qr.startsWith("HGQR1\nparts\n")) {
            throw new IllegalStateException("Unexpected HyperGet QR type");
        }
        if (args.length > 2) qr = qr.replaceFirst("HG1:[0-9.]+:", "HG1:" + args[2] + ":");
        var matrix = new QRCodeWriter().encode(qr, BarcodeFormat.QR_CODE, 300, 300);
        var img = new BufferedImage(640, 480, BufferedImage.TYPE_INT_RGB);
        for (int y=0; y<480; y++) for (int x=0; x<640; x++) {
            boolean black = x>=170 && x<470 && y>=90 && y<390 && matrix.get(x-170, y-90);
            img.setRGB(x, y, black ? 0 : -1);
        }
        ImageIO.write(img, "png", new File(args[1]));
        String[] fields = qr.split("\n");
        // Only report the network address, never the one-use connection secret.
        System.out.println(fields[3].split(":")[1] + ":" + fields[3].split(":")[2]);
        if (fields.length == 6) System.out.println("Wi-Fi Direct QR includes a temporary network");
    }
}
