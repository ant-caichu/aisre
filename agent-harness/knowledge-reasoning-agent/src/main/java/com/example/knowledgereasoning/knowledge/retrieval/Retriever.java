package com.example.knowledgereasoning.knowledge.retrieval;

import com.example.knowledgereasoning.knowledge.model.RetrievalHit;
import java.util.List;

/** 应用层检索接口；换成向量检索时只需换实现。 */
@FunctionalInterface
public interface Retriever {

    List<RetrievalHit> retrieve(String query, int topK);
}
