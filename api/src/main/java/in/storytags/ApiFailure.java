package in.storytags;

final class ApiFailure extends RuntimeException {
    private static final long serialVersionUID = 1L;
    final int status;
    final int retryAfter;

    ApiFailure(int status) {
        this(status, 0);
    }

    ApiFailure(int status, int retryAfter) {
        this.status = status;
        this.retryAfter = retryAfter;
    }
}
