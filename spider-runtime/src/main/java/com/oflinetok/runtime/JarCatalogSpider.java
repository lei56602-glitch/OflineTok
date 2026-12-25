package com.oflinetok.runtime;

import com.github.catvod.crawler.Spider;

import java.util.HashMap;
import java.util.List;

/**
 * Per-request handle around a cached TVBox spider instance. Closing the handle must not tear
 * down the shared plugin instance (its {@code net}/{@code local}/{@code js} state lives across
 * requests), so {@link #close()} is a no-op.
 */
final class JarCatalogSpider extends Spider {
    private final Spider delegate;

    JarCatalogSpider(Spider delegate) {
        this.delegate = delegate;
    }

    @Override
    public String homeContent(boolean filter) throws Exception {
        return delegate.homeContent(filter);
    }

    @Override
    public String homeVideoContent() throws Exception {
        return delegate.homeVideoContent();
    }

    @Override
    public String categoryContent(String tid, String pg, boolean filter, HashMap<String, String> extend) throws Exception {
        return delegate.categoryContent(tid, pg, filter, extend);
    }

    @Override
    public String detailContent(List<String> ids) throws Exception {
        return delegate.detailContent(ids);
    }

    @Override
    public String searchContent(String key, boolean quick) throws Exception {
        return delegate.searchContent(key, quick);
    }

    @Override
    public String searchContent(String key, boolean quick, String pg) throws Exception {
        return delegate.searchContent(key, quick, pg);
    }

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        return delegate.playerContent(flag, id, vipFlags);
    }

    @Override
    public String liveContent(String url) throws Exception {
        return delegate.liveContent(url);
    }

    @Override
    public Object[] proxy(java.util.Map<String, String> params) throws Exception {
        return delegate.proxy(params);
    }

    @Override
    public void destroy() {
    }

    @Override
    public void close() {
    }
}