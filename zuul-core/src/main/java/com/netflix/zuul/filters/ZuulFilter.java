/*
 * Copyright 2018 Netflix, Inc.
 *
 *      Licensed under the Apache License, Version 2.0 (the "License");
 *      you may not use this file except in compliance with the License.
 *      You may obtain a copy of the License at
 *
 *          http://www.apache.org/licenses/LICENSE-2.0
 *
 *      Unless required by applicable law or agreed to in writing, software
 *      distributed under the License is distributed on an "AS IS" BASIS,
 *      WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *      See the License for the specific language governing permissions and
 *      limitations under the License.
 */
package com.netflix.zuul.filters;

import com.netflix.zuul.Filter;
import com.netflix.zuul.FilterCategory;
import com.netflix.zuul.FilterConstraint;
import com.netflix.zuul.exception.ZuulFilterConcurrencyExceededException;
import com.netflix.zuul.message.ZuulMessage;
import io.netty.handler.codec.http.HttpContent;
import java.util.concurrent.CompletableFuture;
import rx.Observable;

/**
 * Base interface for ZuulFilters
 *
 * @author Mikey Cohen
 *         Date: 10/27/11
 *         Time: 3:03 PM
 */
public interface ZuulFilter<I extends ZuulMessage, O extends ZuulMessage> extends ShouldFilter<I> {
    boolean isDisabled();

    String filterName();

    /**
     * filterOrder() must also be defined for a filter. Filters may have the same filterOrder if precedence is not
     * important for a filter. filterOrders do not need to be sequential.
     *
     * @return the int order of a filter
     */
    default int filterOrder() {
        Filter f = getClass().getAnnotation(Filter.class);
        if (f != null) {
            return f.order();
        }
        throw new UnsupportedOperationException("not implemented");
    }

    /**
     * to classify a filter by type. Standard types in Zuul are "in" for pre-routing filtering,
     * "end" for routing to an origin, "out" for post-routing filters.
     *
     * @return FilterType
     */
    default FilterType filterType() {
        Filter f = getClass().getAnnotation(Filter.class);
        if (f != null) {
            return f.type();
        }
        throw new UnsupportedOperationException("not implemented");
    }

    /**
     * Classify a filter by category.
     *
     * @return FilterCategory the classification of this filter
     */
    default FilterCategory category() {
        Filter f = getClass().getAnnotation(Filter.class);
        if (f != null) {
            return f.category();
        } else {
            return FilterCategory.UNSPECIFIED;
        }
    }

    default Class<? extends FilterConstraint>[] constraints() {
        Filter annotation = getClass().getAnnotation(Filter.class);
        if (annotation != null) {
            return annotation.constraints();
        } else {
            return null;
        }
    }

    /**
     * Whether this filter's shouldFilter() method should be checked, and apply() called, even
     * if SessionContext.stopFilterProcessing has been set.
     *
     * @return boolean
     */
    boolean overrideStopFilterProcessing();

    /**
     * Called by zuul filter runner before sending request through this filter. The filter can throw
     * ZuulFilterConcurrencyExceededException if it has reached its concurrent requests limit and does
     * not wish to process the request. Generally only useful for async filters.
     */
    void incrementConcurrency() throws ZuulFilterConcurrencyExceededException;

    /**
     * @deprecated Override {@link #applyAsync} instead. Will be removed in a future version of Zuul.
     */
    @Deprecated
    @SuppressWarnings("deprecation")
    default Observable<O> applyAsyncObservable(I input) {
        CompletableFuture<O> future = applyAsync(input);
        return Observable.create(subscriber -> {
            future.whenComplete((result, error) -> {
                if (error != null) {
                    subscriber.onError(error);
                } else {
                    subscriber.onNext(result);
                    subscriber.onCompleted();
                }
            });
        });
    }

    /**
     * If shouldFilter() is true, this method will be invoked. This is the core method of a ZuulFilter.
     */
    @SuppressWarnings("deprecation")
    default CompletableFuture<O> applyAsync(I input) {
        CompletableFuture<O> future = new CompletableFuture<>();
        applyAsyncObservable(input)
                .subscribe(future::complete, future::completeExceptionally, () -> future.complete(null));
        return future;
    }

    /**
     * Called by zuul filter after request is processed by this filter.
     *
     */
    void decrementConcurrency();

    default FilterSyncType getSyncType() {
        Filter f = getClass().getAnnotation(Filter.class);
        if (f != null) {
            return f.sync();
        }
        throw new UnsupportedOperationException("not implemented");
    }

    /**
     * Choose a default message to use if the applyAsync() method throws an exception.
     *
     * @return ZuulMessage
     */
    O getDefaultOutput(I input);

    /**
     * Filter indicates it needs to read and buffer whole body before it can operate on the messages by returning true.
     * The decision can be made at runtime, looking at the request type. For example if the incoming message is a MSL
     * message MSL decryption filter can return true here to buffer whole MSL message before it tries to decrypt it.
     * @return true if this filter needs to read whole body before it can run, false otherwise
     */
    boolean needsBodyBuffered(I input);

    /**
     * Optionally transform HTTP content chunk received.
     *
     * <p>Reference counting contract for {@code chunk}:
     *
     * <ul>
     *   <li>Returning the same instance that was passed in hands ownership back to the caller, which remains
     *       responsible for releasing it. Implementations must not release it.
     *   <li>Returning a different, non-null instance leaves the caller responsible for releasing exactly one
     *       reference of the original {@code chunk}. Implementations must not release it themselves, otherwise the
     *       original is released twice.
     *   <li>Returning {@code null} transfers ownership of {@code chunk} to the implementation, which must then
     *       release it (or hand it to something that will, such as {@code Channel.writeAndFlush}).
     * </ul>
     *
     * <p>Releasing more than the single reference owned by the caller is never safe: an {@link HttpContent} decoded
     * by Netty is typically a retained slice of the codec's cumulation buffer, and depending on the allocator in use
     * that slice may share its reference count with the buffer it was sliced from. Over-releasing it deallocates the
     * cumulation buffer while the codec is still decoding, which breaks the connection mid-response.
     */
    default HttpContent processContentChunk(ZuulMessage zuulMessage, HttpContent chunk) {
        return chunk;
    }

    /**
     * Whether this filter transforms streaming body chunks in processContentChunk.
     * Given filters _generally_ do not process chunks, this allows the filter running to
     * skip processing shouldFilter for every chunk.
     */
    default boolean processesContentChunks() {
        return true;
    }

    /**
     * Determines if the given filterClass overrides processContentChunk.
     */
    static boolean overridesProcessContentChunk(Class<?> filterClass) {
        try {
            return filterClass
                            .getMethod("processContentChunk", ZuulMessage.class, HttpContent.class)
                            .getDeclaringClass()
                    != ZuulFilter.class;
        } catch (NoSuchMethodException e) {
            // fallback to assuming it does
            return true;
        }
    }
}
