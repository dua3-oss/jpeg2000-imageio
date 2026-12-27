import com.dua3.jpeg2000.imageio.Jpeg2000ReaderSpi;
import com.dua3.jpeg2000.imageio.Jpeg2000WriterSpi;
import org.jspecify.annotations.NullMarked;

/** An ImageIO provider for JPEG 2000. */
@NullMarked
module com.dua3.jpeg2000.imageio {
    requires transitive java.desktop;
    requires org.jspecify;
    requires org.apache.logging.log4j;

    exports com.dua3.jpeg2000.imageio;

    provides javax.imageio.spi.ImageReaderSpi with Jpeg2000ReaderSpi;
    provides javax.imageio.spi.ImageWriterSpi with Jpeg2000WriterSpi;
}
