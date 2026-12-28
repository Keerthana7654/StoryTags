package in.storytags;

final class ApiFailure extends RuntimeException {
    private static final long serialVersionUID = 1L;
    final int status;

    ApiFailure(int status) {
        this.status = status;
    }
}
