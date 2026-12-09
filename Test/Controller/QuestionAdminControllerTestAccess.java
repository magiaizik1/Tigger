package Controller;

import Model.AdminAuthService;
import Model.AdminSession;
import Model.QuestionAdminService;
import View.AdminLoginView;
import View.QuestionAdminView;
import java.util.Optional;
import java.util.function.Function;

/** Test-only access to the controller's package-private authentication seam. */
public final class QuestionAdminControllerTestAccess {
    private QuestionAdminControllerTestAccess() {}

    public static QuestionAdminController create(QuestionAdminService service,
            AdminAuthService auth, AdminLoginView login, QuestionAdminView view,
            Function<char[], Optional<AdminSession>> authenticate) {
        return new QuestionAdminController(service, auth, login, view, authenticate);
    }
}
