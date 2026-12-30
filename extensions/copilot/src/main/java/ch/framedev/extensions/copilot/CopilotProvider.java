package ch.framedev.extensions.copilot;

import java.util.function.Consumer;

interface CopilotProvider extends AutoCloseable {
    record Auth(boolean authenticated, String login, String detail) {}
    void prepare() throws Exception;
    Auth status() throws Exception;
    Auth login(Consumer<String> output) throws Exception;
    Auth logout() throws Exception;
    String request(String prompt, Consumer<String> delta) throws Exception;
    void cancel();
    @Override void close();
}
