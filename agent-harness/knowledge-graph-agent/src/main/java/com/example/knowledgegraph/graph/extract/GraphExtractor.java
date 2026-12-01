package com.example.knowledgegraph.graph.extract;

import com.example.knowledgegraph.corpus.CorpusDocument;

/** 从单篇语料抽取实体和关系。 */
public interface GraphExtractor {

    ExtractionResult extract(CorpusDocument document);
}
