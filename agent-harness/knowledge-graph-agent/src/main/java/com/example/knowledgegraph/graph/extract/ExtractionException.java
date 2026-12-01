package com.example.knowledgegraph.graph.extract;

/** LLM 抽取失败（调用异常、超时、非法 JSON 等）。 */
public class ExtractionException extends RuntimeException {

    public ExtractionException(String message) {
        super(message);
    }

    public ExtractionException(String message, Throwable cause) {
        super(message, cause);
    }
}
