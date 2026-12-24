/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.nageoffer.ai.ragent.rag.core.keyword;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import com.nageoffer.ai.ragent.core.chunk.model.EmbeddedChunk;
import com.nageoffer.ai.ragent.framework.convention.RetrievedChunk;
import com.nageoffer.ai.ragent.rag.config.KeywordProperties;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.IntPoint;
import org.apache.lucene.document.StoredField;
import org.apache.lucene.document.StringField;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.ScoreDoc;
import org.apache.lucene.search.SearcherManager;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.search.TopDocs;
import org.apache.lucene.search.BooleanQuery.Builder;
import org.apache.lucene.store.FSDirectory;
import org.apache.lucene.store.Directory;
import org.apache.lucene.util.QueryBuilder;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/**
 * 基于 Lucene 的关键词索引 + 检索服务，{@code rag.keyword.type=lucene} 时才装配
 * <p>
 * 与 ES 后端同契约：文档主键取 chunkId（字段 {@value #F_CHUNK_ID}），与向量库主键对齐，
 * 保证跨模态去重与 RRF 融合一致；所有知识库写同一份磁盘索引、以 {@value #F_COLLECTION} 区分
 * <p>
 * 与 ES 后端的取舍：ES 版依赖独立集群 + IK 插件（部署最重组件），Lucene 版单进程零外部依赖，
 * 索引落本地磁盘、随应用启停；写侧每批 commit + SearcherManager NRT 刷新，重启不丢、检索即见
 */
@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "rag.keyword", name = "type", havingValue = "lucene")
public class LuceneKeywordIndexService implements KeywordIndexService {

    static final String F_CHUNK_ID = "chunk_id";
    static final String F_CONTENT = "content";
    static final String F_COLLECTION = "collection_name";
    static final String F_DOC_ID = "doc_id";
    static final String F_CHUNK_INDEX = "chunk_index";

    private final KeywordProperties keywordProperties;

    private Analyzer analyzer;
    private Directory directory;
    private IndexWriter writer;
    private SearcherManager searcherManager;

    @PostConstruct
    public void init() throws IOException {
        String indexDir = keywordProperties.getLucene().getIndexDir();
        analyzer = LuceneKeywordAnalyzer.create(keywordProperties.getLucene().getAnalyzer());
        directory = FSDirectory.open(Paths.get(indexDir));
        IndexWriterConfig config = new IndexWriterConfig(analyzer);
        config.setOpenMode(IndexWriterConfig.OpenMode.CREATE_OR_APPEND);
        writer = new IndexWriter(directory, config);
        // NRT 管理器：写入后 maybeRefresh 即可被检索到，不等 commit；commit 只管宕机持久化
        searcherManager = new SearcherManager(writer, null);
        log.info("Lucene 关键词索引已就绪, dir={}, docs={}", indexDir, writer.getDocStats().numDocs);
    }

    @PreDestroy
    public void shutdown() {
        closeQuietly(searcherManager);
        closeQuietly(writer);
        closeQuietly(directory);
    }

    @Override
    public void indexDocumentChunks(String collectionName, String docId, List<EmbeddedChunk> chunks) {
        if (CollUtil.isEmpty(chunks)) {
            return;
        }
        try {
            for (EmbeddedChunk chunk : chunks) {
                writer.updateDocuments(new Term(F_CHUNK_ID, chunk.chunkId()),
                        List.of(buildDocument(collectionName, docId, chunk)));
            }
            commitAndRefresh();
            log.info("Lucene 关键词索引写入成功, collection={}, docId={}, rows={}", collectionName, docId, chunks.size());
        } catch (Exception e) {
            throw new RuntimeException("Lucene 关键词索引写入失败, collection=" + collectionName + ", docId=" + docId, e);
        }
    }

    @Override
    public void updateChunk(String collectionName, String docId, EmbeddedChunk chunk) {
        indexDocumentChunks(collectionName, docId, List.of(chunk));
    }

    @Override
    public void deleteDocumentIndex(String collectionName, String docId) {
        try {
            BooleanQuery query = new Builder()
                    .add(new TermQuery(new Term(F_COLLECTION, collectionName)), BooleanClause.Occur.MUST)
                    .add(new TermQuery(new Term(F_DOC_ID, docId)), BooleanClause.Occur.MUST)
                    .build();
            writer.deleteDocuments(query);
            commitAndRefresh();
            log.info("Lucene 关键词索引按文档删除成功, collection={}, docId={}", collectionName, docId);
        } catch (Exception e) {
            throw new RuntimeException("Lucene 关键词索引删除失败, collection=" + collectionName + ", docId=" + docId, e);
        }
    }

    @Override
    public void deleteChunkById(String collectionName, String chunkId) {
        try {
            // chunkId 为全局唯一雪花主键，直接按主键字段删除，无需再限定 collection_name
            writer.deleteDocuments(new Term(F_CHUNK_ID, chunkId));
            commitAndRefresh();
            log.info("Lucene 关键词索引按 chunk 删除成功, collection={}, chunkId={}", collectionName, chunkId);
        } catch (Exception e) {
            throw new RuntimeException("Lucene 关键词索引删除失败, collection=" + collectionName + ", chunkId=" + chunkId, e);
        }
    }

    @Override
    public void deleteChunksByIds(String collectionName, List<String> chunkIds) {
        if (CollUtil.isEmpty(chunkIds)) {
            return;
        }
        try {
            Term[] terms = chunkIds.stream().map(id -> new Term(F_CHUNK_ID, id)).toArray(Term[]::new);
            writer.deleteDocuments(terms);
            commitAndRefresh();
            log.info("Lucene 关键词索引批量删除成功, collection={}, count={}", collectionName, chunkIds.size());
        } catch (Exception e) {
            throw new RuntimeException("Lucene 关键词索引批量删除失败, collection=" + collectionName, e);
        }
    }

    @Override
    public void deleteByCollection(String collectionName) {
        try {
            writer.deleteDocuments(new Term(F_COLLECTION, collectionName));
            commitAndRefresh();
            log.info("Lucene 关键词索引按知识库删除成功, collection={}", collectionName);
        } catch (Exception e) {
            throw new RuntimeException("Lucene 关键词索引按知识库删除失败, collection=" + collectionName, e);
        }
    }

    /**
     * 在共享索引内做 BM25 关键词检索
     * <p>
     * 读写同属一个服务：SearcherManager 由 IndexWriter 派生，放这里才能保证「写完即见」的刷新时序
     * 由写侧统一驱动，检索侧不感知写侧实现
     *
     * @param query           查询文本（已重写）
     * @param collectionNames 空表示不限库（全局），否则 terms 过滤限定知识库范围
     * @param topK            召回数量
     */
    public List<RetrievedChunk> search(String query, List<String> collectionNames, int topK) {
        if (StrUtil.isBlank(query) || topK <= 0 || searcherManager == null) {
            return List.of();
        }
        IndexSearcher searcher = null;
        try {
            searcherManager.maybeRefresh();
            searcher = searcherManager.acquire();

            Query lexical = new QueryBuilder(analyzer).createBooleanQuery(F_CONTENT, query, BooleanClause.Occur.SHOULD);
            if (lexical == null) {
                // 查询文本切不出任何词项（如全停用符），视作无命中
                return List.of();
            }

            Builder builder = new Builder().add(lexical, BooleanClause.Occur.MUST);
            if (CollUtil.isNotEmpty(collectionNames)) {
                Builder scope = new Builder();
                for (String collectionName : collectionNames) {
                    scope.add(new TermQuery(new Term(F_COLLECTION, collectionName)), BooleanClause.Occur.SHOULD);
                }
                builder.add(scope.build(), BooleanClause.Occur.FILTER);
            }

            TopDocs topDocs = searcher.search(builder.build(), topK);
            List<RetrievedChunk> results = new ArrayList<>(topDocs.scoreDocs.length);
            for (ScoreDoc scoreDoc : topDocs.scoreDocs) {
                Document doc = searcher.storedFields().document(scoreDoc.doc);
                results.add(RetrievedChunk.builder()
                        .id(doc.get(F_CHUNK_ID))
                        .text(doc.get(F_CONTENT))
                        .collectionName(doc.get(F_COLLECTION))
                        .score(scoreDoc.score)
                        .build());
            }
            return results;
        } catch (Exception e) {
            log.error("Lucene 关键词检索失败, collections={}, query={}", collectionNames, query, e);
            return List.of();
        } finally {
            if (searcher != null) {
                try {
                    searcherManager.release(searcher);
                } catch (IOException e) {
                    log.warn("Lucene Searcher 释放失败: {}", e.getMessage());
                }
            }
        }
    }

    private Document buildDocument(String collectionName, String docId, EmbeddedChunk chunk) {
        Document doc = new Document();
        doc.add(new StringField(F_CHUNK_ID, chunk.chunkId(), Field.Store.YES));
        // TextField 走分析器建倒排；StringField 精确匹配，两者按字段语义分开
        doc.add(new TextField(F_CONTENT, StrUtil.nullToEmpty(chunk.content()), Field.Store.YES));
        if (collectionName != null) {
            doc.add(new StringField(F_COLLECTION, collectionName, Field.Store.YES));
        }
        if (docId != null) {
            doc.add(new StringField(F_DOC_ID, docId, Field.Store.YES));
        }
        doc.add(new IntPoint(F_CHUNK_INDEX, chunk.index()));
        doc.add(new StoredField(F_CHUNK_INDEX, chunk.index()));
        return doc;
    }

    /**
     * 每批写入后 commit（宕机不丢）+ NRT 刷新（立即可检索）
     * <p>
     * 向量库同批写入 PG 是事务提交，这里对齐同一节奏：批量入库场景下每批一 commit 的
     * fsync 开销可接受；若后续接高频单条更新，可改为定时 commit + 写后仅 maybeRefresh
     */
    private void commitAndRefresh() throws IOException {
        writer.commit();
        searcherManager.maybeRefresh();
    }

    private void closeQuietly(java.io.Closeable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (Exception e) {
            log.warn("Lucene 资源关闭失败: {}", e.getMessage());
        }
    }
}
