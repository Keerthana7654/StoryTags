package in.storytags;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

interface Owners extends Repository<Owner, UUID> {
    Optional<Owner> findByDigest(byte[] digest);

    @Modifying
    @Transactional
    @Query(value = "insert into owners(digest) values (?1) on conflict (digest) do nothing", nativeQuery = true)
    int register(byte[] digest);
}
