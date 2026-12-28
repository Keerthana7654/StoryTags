package in.storytags;

import java.util.UUID;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "owners")
class Owner {
    @Id
    private UUID id;
    private byte[] digest;

    protected Owner() {}

    UUID id() {
        return id;
    }

    boolean matches(byte[] candidate) {
        return java.security.MessageDigest.isEqual(digest, candidate);
    }
}
