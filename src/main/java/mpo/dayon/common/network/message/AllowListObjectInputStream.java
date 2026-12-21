package mpo.dayon.common.network.message;

import java.io.IOException;
import java.io.InputStream;
import java.io.InvalidClassException;
import java.io.ObjectInputStream;
import java.io.ObjectStreamClass;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Only deserializes the allowed classes, checked by name before a class is loaded.
 * Used instead of an ObjectInputFilter, which is not available on Android.
 */
public class AllowListObjectInputStream extends ObjectInputStream {

    private final Set<String> allowedClassNames;

    public AllowListObjectInputStream(InputStream in, Set<String> allowedClassNames) throws IOException {
        super(in);
        this.allowedClassNames = Collections.unmodifiableSet(new HashSet<>(allowedClassNames));
    }

    @Override
    protected Class<?> resolveClass(ObjectStreamClass desc) throws IOException, ClassNotFoundException {
        if (!allowedClassNames.contains(desc.getName())) {
            throw new InvalidClassException(desc.getName(), "rejected by the allow list");
        }
        return super.resolveClass(desc);
    }

    @Override
    protected Class<?> resolveProxyClass(String[] interfaces) throws InvalidClassException {
        throw new InvalidClassException("proxy", "rejected by the allow list");
    }
}
