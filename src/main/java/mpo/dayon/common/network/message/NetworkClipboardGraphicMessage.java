package mpo.dayon.common.network.message;

import mpo.dayon.common.network.TransferableImage;

import java.io.IOException;
import java.io.InputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.Set;

public class NetworkClipboardGraphicMessage extends NetworkMessage {

    private static final Set<String> ALLOWED_CLASSES = Set.of(TransferableImage.class.getName());

    private TransferableImage payload;
    private int size;

    public NetworkClipboardGraphicMessage(TransferableImage payload) {
        if (payload == null) {
            return;
        }
        this.payload = payload;
        this.size = payload.getEstimatedSize();
    }

    /**
     * The main stream only carries this one serialized class
     */
    public static ObjectInputStream newObjectInputStream(InputStream in) throws IOException {
        return new AllowListObjectInputStream(in, ALLOWED_CLASSES);
    }

    @SuppressWarnings("squid:S5135") // false positive: see newObjectInputStream, called by the NetworkEngine
    public static NetworkClipboardGraphicMessage unmarshall(ObjectInputStream in) throws IOException, ClassNotFoundException {
        return new NetworkClipboardGraphicMessage((TransferableImage) in.readUnshared());
    }

    public TransferableImage getGraphic() {
        return payload;
    }

    @Override
    public NetworkMessageType getType() {
        return NetworkMessageType.CLIPBOARD_GRAPHIC;
    }

    @Override
    public int getWireSize() {
        return 1 + size;
    }

    @Override
    public void marshall(ObjectOutputStream out) throws IOException {
        marshallEnum(out, getType());
        out.writeObject(payload);
    }

    @Override
    public String toString() {
        return "Clipboard graphic";
    }

}
