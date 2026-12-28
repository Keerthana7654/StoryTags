package in.storytags;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.TransactionException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
class Problems {
    @ExceptionHandler(Exception.class)
    void handle(Exception error, HttpServletResponse response) throws IOException {
        if (response.isCommitted()) {
            // A truncated response must not be completed with a JSON error body.
            throw new IOException("Transfer interrupted");
        }
        if (error instanceof ApiFailure failure) {
            write(response, failure);
            return;
        }
        int status = switch (error) {
            case DataAccessException ignored -> 503;
            case TransactionException ignored -> 503;
            case IOException ignored -> 503;
            case ErrorResponse web -> web.getStatusCode().value();
            default -> 500;
        };
        write(response, status);
    }

    static void headers(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Content-Type-Options", "nosniff");
    }

    static void write(HttpServletResponse response, ApiFailure failure) throws IOException {
        if (failure.retryAfter > 0) response.setIntHeader("Retry-After", failure.retryAfter);
        write(response, failure.status);
    }

    static void write(HttpServletResponse response, int status) throws IOException {
        response.resetBuffer();
        headers(response);
        response.setStatus(status);
        if (status == 401) response.setHeader("WWW-Authenticate", "Bearer realm=\"StoryTags\"");
        String title = switch (status) {
            case 413 -> "Payload Too Large";
            case 414 -> "URI Too Long";
            default -> HttpStatus.valueOf(status).getReasonPhrase();
        };
        byte[] json = ("{\"type\":\"about:blank\",\"title\":\"" + title + "\",\"status\":" + status + "}")
                .getBytes(StandardCharsets.UTF_8);
        response.setContentType("application/problem+json");
        response.setContentLength(json.length);
        response.getOutputStream().write(json);
    }
}
