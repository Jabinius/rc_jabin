package com.rcjabin.notification.gateway;

import org.apache.http.Header;
import org.apache.http.HttpEntity;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpDelete;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.client.methods.HttpPatch;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.client.methods.HttpPut;
import org.apache.http.client.methods.HttpUriRequest;
import org.apache.http.client.methods.RequestBuilder;
import org.apache.http.conn.ConnectTimeoutException;
import org.apache.http.entity.ContentType;
import org.apache.http.entity.StringEntity;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClients;
import org.apache.http.util.EntityUtils;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
public class ApacheHttpTransport implements HttpTransport {
    private final CloseableHttpClient client;

    public ApacheHttpTransport() {
        RequestConfig config = RequestConfig.custom()
                .setConnectTimeout(2000)
                .setConnectionRequestTimeout(2000)
                .setSocketTimeout(3000)
                .build();
        this.client = HttpClients.custom().setDefaultRequestConfig(config).build();
    }

    @Override
    public RawHttpResponse execute(OutboundRequest request) {
        HttpUriRequest httpRequest = build(request);
        try (CloseableHttpResponse response = client.execute(httpRequest)) {
            Map<String, List<String>> headers = new LinkedHashMap<String, List<String>>();
            for (Header header : response.getAllHeaders()) {
                List<String> values = headers.get(header.getName());
                if (values == null) {
                    values = new ArrayList<String>();
                    headers.put(header.getName(), values);
                }
                values.add(header.getValue());
            }
            HttpEntity entity = response.getEntity();
            String body = entity == null ? "" : EntityUtils.toString(entity, StandardCharsets.UTF_8);
            return new RawHttpResponse(response.getStatusLine().getStatusCode(), headers, body);
        } catch (ConnectTimeoutException connectTimeout) {
            throw new TransportException("连接供应商超时", false, connectTimeout);
        } catch (SocketTimeoutException readTimeout) {
            throw new TransportException("读取供应商响应超时", true, readTimeout);
        } catch (IOException io) {
            throw new TransportException("供应商网络调用失败", true, io);
        }
    }

    private static HttpUriRequest build(OutboundRequest request) {
        RequestBuilder builder = RequestBuilder.create(request.getMethod()).setUri(request.getUrl());
        for (Map.Entry<String, String> entry : request.getHeaders().entrySet()) {
            builder.setHeader(entry.getKey(), entry.getValue());
        }
        if (request.getBody() != null && !request.getBody().isEmpty()) {
            String contentType = request.getHeaders().get("Content-Type");
            ContentType type = contentType == null ? ContentType.APPLICATION_JSON : ContentType.parse(contentType);
            builder.setEntity(new StringEntity(request.getBody(), type));
        }
        return builder.build();
    }
}
