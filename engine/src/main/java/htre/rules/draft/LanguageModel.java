package htre.rules.draft;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;

/** Answers a prompt with JSON that follows a schema. */
interface LanguageModel {

    /** @throws ModelException with a reason to show to the user, if there is no usable answer */
    JsonNode generate(String system, String prompt, JsonNode schema) throws ModelException;

    /** Why a model gave no answer. */
    final class ModelException extends IOException {
        private static final long serialVersionUID = 1L;

        ModelException(String message) {
            super(message);
        }

        ModelException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
