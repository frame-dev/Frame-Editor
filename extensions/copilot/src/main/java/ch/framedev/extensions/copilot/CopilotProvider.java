package ch.framedev.extensions.copilot;

import java.util.function.Consumer;

interface CopilotProvider extends AutoCloseable {
    record Auth(boolean authenticated, String login, String detail) {}
    record Model(String id,String name,java.util.List<String> efforts) {
        public Model { efforts=java.util.List.copyOf(efforts); }
        @Override public String toString(){return name;}
    }
    default java.util.List<Model> models() throws Exception {return java.util.List.of();}
    default String request(String prompt, String model,String effort,Consumer<String> delta) throws Exception {return request(prompt,delta);}
    void prepare() throws Exception;
    Auth status() throws Exception;
    Auth login(Consumer<String> output) throws Exception;
    Auth logout() throws Exception;
    String request(String prompt, Consumer<String> delta) throws Exception;
    void cancel();
    @Override void close();
}
