package com.rcjabin.notification.support;

import com.rcjabin.notification.domain.NotificationTask;
import com.rcjabin.notification.gateway.OutboundHttpGateway;
import com.rcjabin.notification.gateway.OutboundRequest;
import com.rcjabin.notification.gateway.RawHttpResponse;
import com.rcjabin.notification.gateway.TransportException;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

public final class ScriptedGateway implements OutboundHttpGateway {
    private final Deque<Object> mutations = new ArrayDeque<Object>();
    private final Deque<Object> queries = new ArrayDeque<Object>();
    private int mutationCalls;
    private int queryCalls;
    private final List<OutboundRequest> mutationRequests = new ArrayList<OutboundRequest>();

    public ScriptedGateway mutation(Object outcome) { mutations.add(outcome); return this; }
    public ScriptedGateway query(Object outcome) { queries.add(outcome); return this; }

    @Override
    public RawHttpResponse execute(NotificationTask task, String operation, boolean statusQuery, OutboundRequest request) {
        Deque<Object> source = statusQuery ? queries : mutations;
        if (statusQuery) queryCalls++; else { mutationCalls++; mutationRequests.add(request); }
        if (source.isEmpty()) throw new AssertionError("缺少脚本化响应: " + operation);
        Object outcome = source.removeFirst();
        if (outcome instanceof TransportException) throw (TransportException) outcome;
        return (RawHttpResponse) outcome;
    }

    public int getMutationCalls() { return mutationCalls; }
    public int getQueryCalls() { return queryCalls; }
    public List<OutboundRequest> getMutationRequests() { return new ArrayList<OutboundRequest>(mutationRequests); }
}
