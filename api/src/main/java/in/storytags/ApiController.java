package in.storytags;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class ApiController {
    private static final Set<String> CATEGORIES = Set.of("abuse", "privacy", "rights", "other");
    private final Owners owners;
    private final TagService tags;
    private final BlobService blobs;
    private final Cleanup cleanup;
    private final RateLimits limits;

    ApiController(Owners owners, TagService tags, BlobService blobs, Cleanup cleanup, RateLimits limits) {
        this.owners = owners;
        this.tags = tags;
        this.blobs = blobs;
        this.cleanup = cleanup;
        this.limits = limits;
    }

    @PostMapping("/owners")
    ResponseEntity<Void> register(HttpServletRequest request) {
        byte[] digest = Inputs.decode(Inputs.field(request, "ownerDigest").textValue(), 400);
        return ResponseEntity.status(owners.register(digest) == 1 ? 201 : 204).build();
    }

    @PostMapping("/tags")
    @ResponseStatus(HttpStatus.CREATED)
    TagService.Draft create(@AuthenticationPrincipal UUID owner, HttpServletRequest request) {
        var photo = Inputs.field(request, "photo");
        if (!photo.isBoolean()) throw new ApiFailure(400);
        return tags.create(owner, photo.booleanValue());
    }

    @GetMapping("/owners/me/tags")
    Map<String, Object> page(@AuthenticationPrincipal UUID owner, HttpServletRequest request) {
        String after = Inputs.single(request, "StoryTags-After", 400);
        return tags.page(owner, after == null ? null : BlobKey.parseId(after));
    }

    @PutMapping("/tags/{id}/blobs/{kind}")
    ResponseEntity<Void> upload(@AuthenticationPrincipal UUID owner, @PathVariable String id,
            @PathVariable String kind, HttpServletRequest request) throws IOException {
        BlobKey key = new BlobKey(BlobKey.parseId(id), BlobKey.Kind.parse(kind));
        Inputs.requireMediaType(request, MediaType.APPLICATION_OCTET_STREAM);
        String state = blobs.upload(owner, key, request.getInputStream(), request.getContentLengthLong());
        return ResponseEntity.noContent().header("StoryTags-State", state).build();
    }

    @GetMapping("/tags/{id}/blobs/{kind}")
    void download(@PathVariable String id, @PathVariable String kind, HttpServletResponse response)
            throws IOException {
        BlobKey key = new BlobKey(BlobKey.parseId(id), BlobKey.Kind.parse(kind));
        try (var download = blobs.download(key)) {
            response.setContentType(MediaType.APPLICATION_OCTET_STREAM_VALUE);
            response.setContentLength(download.expected().length());
            download.transfer(response.getOutputStream());
        }
    }

    @GetMapping("/tags/{id}")
    Map<String, Object> manifest(@PathVariable String id) {
        return tags.manifest(BlobKey.parseId(id));
    }

    @DeleteMapping("/tags/{id}")
    ResponseEntity<?> delete(@AuthenticationPrincipal UUID owner, @PathVariable String id) {
        return cleanup.delete(owner, BlobKey.parseId(id)) ? ResponseEntity.noContent().build()
                : ResponseEntity.accepted().body(Map.of("state", "DELETING"));
    }

    @PostMapping("/tags/{id}/scan")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void scan(@PathVariable String id) {
        tags.scan(BlobKey.parseId(id));
    }

    @PostMapping("/tags/{id}/report")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void report(@PathVariable String id, HttpServletRequest request) {
        report(BlobKey.parseId(id), Inputs.field(request, "category").textValue());
    }

    @PostMapping("/report")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void report(HttpServletRequest request) {
        var fields = Inputs.fields(request, "tagId", "category");
        UUID id = BlobKey.parseId(fields.get("tagId").textValue());
        limits.checkReportTag(request, id);
        report(id, fields.get("category").textValue());
    }

    private void report(UUID id, String category) {
        if (category == null || !CATEGORIES.contains(category)) throw new ApiFailure(400);
        tags.report(id, category);
    }
}
