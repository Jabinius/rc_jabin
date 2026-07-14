package com.rcjabin.notification.report;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

public final class VerificationReportGenerator {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Path REPORT = Paths.get("REPORT");
    private static final Path EVIDENCE = REPORT.resolve("evidence");
    private static final List<String> CATEGORY_ORDER = Arrays.asList(
            "内部受理与幂等", "供应商协议与成功判定", "未知结果与二次确认",
            "条件化重试与补偿", "调度、恢复与治理", "审计与安全");

    private VerificationReportGenerator() {
    }

    public static void main(String[] args) throws Exception {
        Files.createDirectories(EVIDENCE);
        Files.createDirectories(REPORT.resolve("junit"));
        Path sourceCatalog = Paths.get("verification/case-catalog.json");
        Path copiedCatalog = EVIDENCE.resolve("case-catalog.json");
        Files.copy(sourceCatalog, copiedCatalog, StandardCopyOption.REPLACE_EXISTING);

        List<CatalogCase> catalog = MAPPER.readValue(sourceCatalog.toFile(),
                new TypeReference<List<CatalogCase>>() { });
        validateCatalog(catalog);
        List<CaseResult> results = loadResults(catalog);
        writeResults(results);
        copyJUnitReports();
        writeEnvironment();

        Summary summary = summarize(results);
        Path html = REPORT.resolve("结果验证报告.html");
        Files.write(html, renderHtml(results, summary).getBytes(StandardCharsets.UTF_8));
        writeManifest();

        System.out.println("结果验证报告: " + html.toAbsolutePath());
        System.out.println("总体结论: " + summary.overall + "，Case=" + summary.total
                + "，通过=" + summary.passed + "，失败=" + summary.failed
                + "，不完整=" + summary.incomplete);
        if (!"PASS".equals(summary.overall)) {
            throw new IllegalStateException("验证未通过，详见 " + html.toAbsolutePath());
        }
    }

    private static void validateCatalog(List<CatalogCase> catalog) {
        Set<String> ids = new LinkedHashSet<String>();
        for (CatalogCase item : catalog) {
            if (item.caseId == null || item.caseId.trim().isEmpty() || item.category == null) {
                throw new IllegalArgumentException("Case 清单包含无效条目");
            }
            if (!ids.add(item.caseId)) {
                throw new IllegalArgumentException("Case ID 重复: " + item.caseId);
            }
        }
    }

    private static List<CaseResult> loadResults(List<CatalogCase> catalog) throws IOException {
        List<CaseResult> results = new ArrayList<CaseResult>();
        for (CatalogCase declared : catalog) {
            Path evidenceFile = EVIDENCE.resolve("cases").resolve(declared.caseId + ".json");
            if (!Files.exists(evidenceFile)) {
                results.add(CaseResult.missing(declared));
                continue;
            }
            JsonNode evidence;
            try {
                evidence = MAPPER.readTree(evidenceFile.toFile());
            } catch (Exception parseError) {
                results.add(CaseResult.invalid(declared, "证据 JSON 无法解析: " + parseError.getMessage()));
                continue;
            }
            if (!declared.caseId.equals(text(evidence, "caseId"))) {
                results.add(CaseResult.invalid(declared, "证据中的 caseId 与清单不一致"));
                continue;
            }
            String status = text(evidence, "result");
            if (!Arrays.asList("PASS", "FAIL", "INCOMPLETE").contains(status)) {
                status = "INCOMPLETE";
            }
            results.add(new CaseResult(declared.caseId, declared.category, status,
                    text(evidence, "scenario"), text(evidence, "given"),
                    text(evidence, "expected"), evidence.path("actual"),
                    stringArray(evidence.path("requirementIds")),
                    text(evidence, "testClass") + "#" + text(evidence, "testMethod"),
                    text(evidence, "errorMessage"), evidenceFile.toString()));
        }
        Collections.sort(results, Comparator.comparing(CaseResult::getCaseId));
        return results;
    }

    private static void writeResults(List<CaseResult> results) throws IOException {
        try (BufferedWriter writer = Files.newBufferedWriter(EVIDENCE.resolve("case-results.jsonl"),
                StandardCharsets.UTF_8)) {
            for (CaseResult result : results) {
                writer.write(MAPPER.writeValueAsString(result.toMap()));
                writer.newLine();
            }
        }
    }

    private static void copyJUnitReports() throws IOException {
        Path source = Paths.get("target/surefire-reports");
        if (!Files.isDirectory(source)) return;
        try (DirectoryStream<Path> files = Files.newDirectoryStream(source, "TEST-*.xml")) {
            for (Path file : files) {
                Files.copy(file, REPORT.resolve("junit").resolve(file.getFileName()),
                        StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    private static void writeEnvironment() throws IOException {
        Map<String, Object> environment = new LinkedHashMap<String, Object>();
        environment.put("generatedAt", Instant.now().toString());
        environment.put("javaVersion", System.getProperty("java.version"));
        environment.put("javaVendor", System.getProperty("java.vendor"));
        environment.put("osName", System.getProperty("os.name"));
        environment.put("osVersion", System.getProperty("os.version"));
        environment.put("osArch", System.getProperty("os.arch"));
        environment.put("fileEncoding", System.getProperty("file.encoding"));
        environment.put("timezone", ZoneId.systemDefault().getId());
        environment.put("workingDirectory", Paths.get("").toAbsolutePath().normalize().toString());
        environment.put("project", "com.rcjabin:api-notification-service:1.0.0-SNAPSHOT");
        environment.put("javaTarget", "1.8");
        environment.put("springBootVersion", "2.7.18");
        environment.put("mavenVersion", commandOutput("mvn", "-version"));
        environment.put("testEvidence", "JUnit 断言与固定响应脚本");
        MAPPER.writerWithDefaultPrettyPrinter().writeValue(EVIDENCE.resolve("environment.json").toFile(), environment);
    }

    private static Summary summarize(List<CaseResult> results) {
        Summary summary = new Summary();
        summary.total = results.size();
        for (CaseResult result : results) {
            if ("PASS".equals(result.status)) summary.passed++;
            else if ("FAIL".equals(result.status)) summary.failed++;
            else summary.incomplete++;
        }
        summary.overall = summary.failed > 0 ? "FAIL" : summary.incomplete > 0 ? "INCOMPLETE" : "PASS";
        return summary;
    }

    private static String renderHtml(List<CaseResult> results, Summary summary) throws Exception {
        StringBuilder html = new StringBuilder(64000);
        html.append("<!doctype html><html lang=\"zh-CN\"><head><meta charset=\"UTF-8\">")
                .append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
                .append("<title>API 通知系统结果验证报告</title><style>")
                .append("body{margin:0;background:#f5f7fb;color:#172033;font:14px/1.6 -apple-system,BlinkMacSystemFont,'Segoe UI','Microsoft YaHei',sans-serif}")
                .append("main{max-width:1180px;margin:auto;padding:32px 22px 64px}h1{font-size:30px;margin:0 0 6px}h2{margin-top:38px;border-bottom:1px solid #dce2ec;padding-bottom:8px}h3{margin-top:26px}")
                .append(".sub{color:#657084}.cards{display:grid;grid-template-columns:repeat(5,1fr);gap:12px;margin:22px 0}.card,.panel,.case{background:#fff;border:1px solid #dce2ec;border-radius:10px;padding:16px;box-shadow:0 2px 8px #1720330b}.num{font-size:26px;font-weight:700}.PASS{color:#087f5b}.FAIL{color:#c92a2a}.INCOMPLETE{color:#b26a00}")
                .append("table{width:100%;border-collapse:collapse;background:#fff}th,td{border:1px solid #dce2ec;padding:8px;text-align:left;vertical-align:top}th{background:#eef2f8}code,pre{font-family:ui-monospace,SFMono-Regular,Menlo,monospace}pre{white-space:pre-wrap;word-break:break-word;background:#f7f9fc;padding:10px;border-radius:6px}")
                .append(".mind{overflow:auto;background:#fff;border:1px solid #dce2ec;border-radius:10px;padding:14px}.mind svg{min-width:980px}.node{fill:#f8fafc;stroke:#9aa7ba}.root{fill:#273c75;stroke:#273c75}.pass{fill:#e8f7f0;stroke:#2b9a6c}.fail{fill:#fff0f0;stroke:#d64545}.incomplete{fill:#fff5df;stroke:#d38a19}.edge{stroke:#aab4c3;stroke-width:1.4}.label{font-size:12px;fill:#172033}.root-label{font-size:15px;fill:white;font-weight:700}")
                .append(".case{margin:12px 0}.case-head{display:flex;gap:12px;align-items:center}.badge{font-weight:700;border-radius:12px;padding:2px 9px;background:#eef2f8}.meta{display:grid;grid-template-columns:130px 1fr;gap:5px 12px}.small{font-size:12px;color:#657084}")
                .append(".tabs{position:sticky;top:0;z-index:20;display:flex;gap:8px;overflow:auto;padding:10px 0;background:#f5f7fb;border-bottom:1px solid #dce2ec}.tab{white-space:nowrap;border:1px solid #bdc7d7;background:#fff;color:#34405a;border-radius:18px;padding:7px 13px;cursor:pointer}.tab.active{background:#273c75;color:#fff;border-color:#273c75}.tab-panel{display:none}.tab-panel.active{display:block}.raw{max-height:520px;overflow:auto;font-size:12px}.scroll{overflow:auto}.suite-pass{background:#e8f7f0}.suite-fail{background:#fff0f0}details{margin:10px 0}summary{cursor:pointer;font-weight:600;color:#334e8c}")
                .append("@media(max-width:800px){.cards{grid-template-columns:1fr 1fr}.meta{grid-template-columns:1fr}.tabs{top:0}}")
                .append("</style></head><body><main>");
        html.append("<h1>API 通知系统结果验证报告</h1><div class=\"sub\">基于确定性测试断言和持久化证据生成 · ")
                .append(escape(Instant.now().toString())).append("</div>");
        html.append("<div class=\"cards\"><div class=\"card\"><div>总体结论</div><div class=\"num ").append(summary.overall).append("\">").append(summary.overall).append("</div></div>")
                .append(card("Case 总数", summary.total, "")).append(card("通过", summary.passed, "PASS"))
                .append(card("失败", summary.failed, "FAIL")).append(card("不完整", summary.incomplete, "INCOMPLETE")).append("</div>");

        html.append("<nav class=\"tabs\" aria-label=\"报告分页\">")
                .append(tabButton("overview", "总览", true)).append(tabButton("mindmap", "思维导图", false))
                .append(tabButton("trace", "需求追踪", false)).append(tabButton("cases", "Case 结果", false))
                .append(tabButton("junit", "JUnit 明细", false)).append(tabButton("audit", "外呼审计", false))
                .append(tabButton("sql", "SQL 与调度", false)).append(tabButton("evidence", "环境与原始证据", false))
                .append("</nav>");

        html.append("<section class=\"tab-panel active\" data-panel=\"overview\"><h2>验证口径</h2><div class=\"panel\"><p>结论直接来源于 JUnit 断言、固定供应商响应脚本、数据库状态和审计记录。所有必测 Case 均由清单声明；缺失、跳过、证据损坏均计为 INCOMPLETE。</p>")
                .append("<p>内部接口返回 202 仅表示任务已持久化并接受异步处理；供应商操作成功由 HTTP 状态、业务码和状态查询策略共同判定。</p></div></section>");
        html.append("<section class=\"tab-panel\" data-panel=\"mindmap\"><h2>场景思维导图</h2><div class=\"mind\">").append(renderMindMap(results)).append("</div></section>");
        html.append("<section class=\"tab-panel\" data-panel=\"trace\"><h2>需求追踪矩阵</h2><div class=\"scroll\"><table><thead><tr><th>需求编号</th><th>Case</th><th>场景</th><th>断言目标</th><th>结果</th><th>证据</th></tr></thead><tbody>");
        for (CaseResult result : results) {
            html.append("<tr><td>").append(escape(join(result.requirementIds))).append("</td><td><a class=\"case-link\" href=\"#case-")
                    .append(anchor(result.caseId)).append("\">").append(escape(result.caseId)).append("</a></td><td>")
                    .append(escape(result.scenario)).append("</td><td>").append(escape(result.expected)).append("</td><td class=\"")
                    .append(result.status).append("\">").append(result.status).append("</td><td><code>")
                    .append(escape(result.evidenceFile)).append("</code></td></tr>");
        }
        html.append("</tbody></table></div></section>");

        html.append("<section class=\"tab-panel\" data-panel=\"cases\"><h2>逐 Case 验证结果</h2>");
        for (String category : CATEGORY_ORDER) {
            html.append("<h3>").append(escape(category)).append("</h3>");
            for (CaseResult result : results) {
                if (!category.equals(result.category)) continue;
                html.append("<article class=\"case\" id=\"case-").append(anchor(result.caseId)).append("\"><div class=\"case-head\"><strong>")
                        .append(escape(result.caseId)).append("</strong><span class=\"badge ").append(result.status).append("\">")
                        .append(result.status).append("</span></div><div class=\"meta\"><span>场景</span><span>").append(escape(result.scenario)).append("</span>")
                        .append("<span>前置条件</span><span>").append(escape(result.given)).append("</span><span>期望</span><span>")
                        .append(escape(result.expected)).append("</span><span>实际结果</span><pre>").append(escape(pretty(result.actual))).append("</pre>")
                        .append("<span>执行位置</span><code>").append(escape(result.testLocation)).append("</code>");
                if (result.error != null && !result.error.isEmpty()) html.append("<span>失败信息</span><span class=\"FAIL\">").append(escape(result.error)).append("</span>");
                html.append("</div><details><summary>查看完整 Case JSON 证据</summary><pre class=\"raw\">")
                        .append(escape(readIfPresent(Paths.get(result.evidenceFile)))).append("</pre></details></article>");
            }
        }
        html.append("</section>");

        html.append("<section class=\"tab-panel active\" data-panel=\"overview\"><h2>关键设计落实情况</h2><div class=\"panel\"><ul>")
                .append("<li>适配器负责协议转换，成功判定、失败分类、状态查询和交付策略独立注册，统一网关集中执行与审计。</li>")
                .append("<li>稳定业务幂等键与 Payload 指纹共同约束一次真实行为；同键同载荷复用原任务，同键异载荷拒绝。</li>")
                .append("<li>可重试故障进入确定退避；永久业务失败直接进入补偿；结果未知先查询，未确认前不重复修改。</li>")
                .append("<li>文件 H2 保存任务，时间索引只检索到期区间，固定批次领取并通过版本条件更新避免重复执行。</li>")
                .append("<li>高流量异常通过供应商维度聚合暂停和告警治理，修复后按条件批量重放，保留原幂等键。</li>")
                .append("<li>统一审计屏蔽认证信息和个人字段，并保留请求摘要、响应摘要和决策事件。</li></ul></div></section>");
        html.append("<section class=\"tab-panel active\" data-panel=\"overview\"><h2>Corner Case</h2><div class=\"panel\"><table><thead><tr><th>边界情况</th><th>处理与验证</th></tr></thead><tbody>")
                .append(corner("超时但供应商已成功", "进入 VERIFYING，经业务请求号查询 APPLIED 后收敛成功，不重复修改", "UNKNOWN-APPLIED"))
                .append(corner("查询确认未执行", "NOT_FOUND 后沿用原请求号重新调用", "UNKNOWN-NOT-FOUND"))
                .append(corner("查询持续不可用", "有限查询后 SUSPENDED 并告警，修改接口调用次数保持不变", "UNKNOWN-QUERY-UNAVAILABLE"))
                .append(corner("HTTP 200 携带业务失败码", "策略按业务码区分临时失败与永久失败", "AD-200-TEMP-BUSY"))
                .append(corner("HTTP 202", "仅表示供应商受理，后续状态查询确认最终结果", "INVENTORY-202-ACCEPTED"))
                .append(corner("同一幂等键载荷变化", "Payload 指纹冲突，拒绝创建第二条任务", "ACCEPT-DUPLICATE-CONFLICT"))
                .append(corner("进程崩溃窗口", "文件持久化恢复，并依赖状态查询确认下游事实", "RECOVERY-AFTER-DOWNSTREAM-SUCCESS"))
                .append(corner("大量未来任务", "组合时间索引限定到期区间，EXPLAIN 证据验证索引", "SCHEDULE-INDEX-PLAN"))
                .append(corner("并发领取", "版本条件更新只允许一个执行者成功领取", "SCHEDULE-CONCURRENT-CLAIM"))
                .append("</tbody></table></div></section>");
        html.append(renderJUnitTab());
        html.append(renderAuditTab());
        html.append(renderSqlTab());
        html.append("<section class=\"tab-panel\" data-panel=\"evidence\"><h2>持久化证据与运行环境</h2><div class=\"panel\"><ul>")
                .append("<li><code>evidence/case-catalog.json</code>：必测 Case 声明</li><li><code>evidence/cases/*.json</code>：逐 Case 原始结果</li>")
                .append("<li><code>evidence/case-results.jsonl</code>：稳定排序的汇总结果</li><li><code>evidence/sql-explain.txt</code>：调度 SQL 执行计划</li>")
                .append("<li><code>evidence/audit-events.jsonl</code>：统一网关审计样例</li><li><code>junit/TEST-*.xml</code>：标准测试报告</li>")
                .append("<li><code>evidence/artifact-manifest.sha256</code>：报告与证据完整性摘要</li></ul></div>")
                .append(renderEnvironmentAndEvidence()).append("</section>");
        html.append("</main><script>(function(){function show(name){document.querySelectorAll('.tab-panel').forEach(function(p){p.classList.toggle('active',p.dataset.panel===name)});document.querySelectorAll('.tab').forEach(function(b){b.classList.toggle('active',b.dataset.tab===name)});window.scrollTo(0,0)}document.querySelectorAll('.tab').forEach(function(b){b.addEventListener('click',function(){show(b.dataset.tab)})});document.querySelectorAll('.case-link,.mind a').forEach(function(a){a.addEventListener('click',function(){show('cases');setTimeout(function(){var n=document.querySelector(a.getAttribute('href'));if(n)n.scrollIntoView()},0)})});})();</script></body></html>");
        return html.toString();
    }

    private static String renderJUnitTab() throws Exception {
        StringBuilder html = new StringBuilder("<section class=\"tab-panel\" data-panel=\"junit\"><h2>JUnit 测试套件与 Case 明细</h2>");
        List<Path> reports = listFiles(REPORT.resolve("junit"), "TEST-*.xml");
        html.append("<div class=\"panel\"><p>共 ").append(reports.size()).append(" 个测试套件。表格逐项展示 Surefire XML 中的测试方法、耗时和失败详情；折叠区保留移除运行时属性后的 XML 原文。</p></div>");
        for (Path report : reports) {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setExpandEntityReferences(false);
            Document document = factory.newDocumentBuilder().parse(report.toFile());
            Element suite = document.getDocumentElement();
            int failures = intAttribute(suite, "failures") + intAttribute(suite, "errors");
            html.append("<h3>").append(escape(suite.getAttribute("name"))).append("</h3><div class=\"panel ")
                    .append(failures == 0 ? "suite-pass" : "suite-fail").append("\"><strong>tests=")
                    .append(escape(suite.getAttribute("tests"))).append(" · failures=").append(escape(suite.getAttribute("failures")))
                    .append(" · errors=").append(escape(suite.getAttribute("errors"))).append(" · skipped=")
                    .append(escape(suite.getAttribute("skipped"))).append(" · time=").append(escape(suite.getAttribute("time"))).append("s</strong></div>");
            html.append("<div class=\"scroll\"><table><thead><tr><th>测试类</th><th>测试方法</th><th>耗时</th><th>状态</th><th>失败或跳过信息</th></tr></thead><tbody>");
            NodeList cases = suite.getElementsByTagName("testcase");
            for (int i = 0; i < cases.getLength(); i++) {
                Element item = (Element) cases.item(i);
                String status = "PASS";
                String detail = "";
                NodeList children = item.getChildNodes();
                for (int j = 0; j < children.getLength(); j++) {
                    Node child = children.item(j);
                    if ("failure".equals(child.getNodeName()) || "error".equals(child.getNodeName())) {
                        status = "FAIL"; detail = child.getTextContent();
                    } else if ("skipped".equals(child.getNodeName())) {
                        status = "INCOMPLETE"; detail = child.getTextContent();
                    }
                }
                html.append("<tr><td>").append(escape(item.getAttribute("classname"))).append("</td><td>")
                        .append(escape(item.getAttribute("name"))).append("</td><td>").append(escape(item.getAttribute("time")))
                        .append("s</td><td class=\"").append(status).append("\">").append(status).append("</td><td><pre>")
                        .append(escape(detail)).append("</pre></td></tr>");
            }
            String raw = readIfPresent(report).replaceAll("(?s)<properties>.*?</properties>",
                    "<properties omitted=\"运行环境已汇总到环境分页\"/>");
            html.append("</tbody></table></div><details><summary>查看测试套件 XML</summary><pre class=\"raw\">")
                    .append(escape(raw)).append("</pre></details>");
        }
        return html.append("</section>").toString();
    }

    private static String renderAuditTab() throws Exception {
        Path path = EVIDENCE.resolve("audit-events.jsonl");
        List<String> lines = Files.exists(path) ? Files.readAllLines(path, StandardCharsets.UTF_8) : Collections.<String>emptyList();
        StringBuilder html = new StringBuilder("<section class=\"tab-panel\" data-panel=\"audit\"><h2>供应商外呼审计</h2><div class=\"panel\"><p>统一网关记录全部 Demo 外呼。认证 Header 已脱敏，请求与响应摘要可用于关联分析。</p></div>");
        html.append("<div class=\"scroll\"><table><thead><tr><th>时间</th><th>供应商</th><th>操作</th><th>Method</th><th>HTTP</th><th>耗时</th><th>请求摘要</th><th>结果未知</th></tr></thead><tbody>");
        for (String line : lines) {
            JsonNode event = MAPPER.readTree(line);
            html.append("<tr><td>").append(escape(text(event, "timestamp"))).append("</td><td>").append(escape(text(event, "vendor")))
                    .append("</td><td>").append(escape(text(event, "operation"))).append("</td><td>").append(escape(text(event, "httpMethod")))
                    .append("</td><td>").append(escape(text(event, "httpStatus"))).append("</td><td>").append(escape(text(event, "durationMs")))
                    .append("ms</td><td><code>").append(escape(text(event, "requestDigest"))).append("</code></td><td>")
                    .append(escape(text(event, "outcomeUnknown"))).append("</td></tr>");
        }
        html.append("</tbody></table></div><details open><summary>查看完整脱敏审计 JSONL</summary><pre class=\"raw\">")
                .append(escape(readIfPresent(path))).append("</pre></details></section>");
        return html.toString();
    }

    private static String renderSqlTab() throws Exception {
        Path path = EVIDENCE.resolve("sql-explain.txt");
        return "<section class=\"tab-panel\" data-panel=\"sql\"><h2>SQL 执行计划与调度验证</h2>" +
                "<div class=\"panel\"><ul><li>到期查询使用 <code>next_action_at &lt;= ?</code>，只进入到期索引区间。</li>" +
                "<li>最近任务查询使用 <code>next_action_at &gt; ?</code>，用于计算自适应唤醒时间。</li>" +
                "<li>两个计划均需要出现 <code>IDX_NOTIFICATION_TASK_NEXT_ACTION</code> 和 <code>index sorted</code>。</li>" +
                "<li>容量 Case 验证 1000 个未来任务不会混入 3 个到期任务，205 个到期任务按 100、100、5 排空。</li></ul></div>" +
                "<h3>H2 EXPLAIN 原始输出</h3><pre class=\"raw\">" + escape(readIfPresent(path)) + "</pre>" +
                "<h3>相关 Case 原始证据</h3>" + rawEvidence("SCHEDULE-DUE-ONLY") + rawEvidence("SCHEDULE-INDEX-PLAN") +
                rawEvidence("SCHEDULE-BATCH-DRAIN") + rawEvidence("SCHEDULE-CONCURRENT-CLAIM") + "</section>";
    }

    private static String renderEnvironmentAndEvidence() throws Exception {
        StringBuilder html = new StringBuilder();
        html.append("<h3>执行环境</h3><pre>").append(escape(readIfPresent(EVIDENCE.resolve("environment.json")))).append("</pre>");
        html.append("<h3>证据文件完整性</h3><div class=\"scroll\"><table><thead><tr><th>文件</th><th>大小（bytes）</th><th>SHA-256</th></tr></thead><tbody>");
        List<Path> files = new ArrayList<Path>();
        try (Stream<Path> stream = Files.walk(REPORT)) {
            stream.filter(Files::isRegularFile)
                    .filter(path -> !path.getFileName().toString().equals("artifact-manifest.sha256"))
                    .filter(path -> !path.getFileName().toString().equals("结果验证报告.html"))
                    .forEach(files::add);
        }
        Collections.sort(files);
        for (Path file : files) {
            html.append("<tr><td><code>").append(escape(REPORT.relativize(file).toString())).append("</code></td><td>")
                    .append(Files.size(file)).append("</td><td><code>").append(sha256(file)).append("</code></td></tr>");
        }
        html.append("</tbody></table></div><p class=\"small\">最终生成的 <code>artifact-manifest.sha256</code> 还包含 HTML 报告本身的摘要。</p>");
        html.append(rawFile("Case 清单", EVIDENCE.resolve("case-catalog.json")))
                .append(rawFile("Case 汇总 JSONL", EVIDENCE.resolve("case-results.jsonl")));
        return html.toString();
    }

    private static String rawEvidence(String caseId) throws Exception {
        return rawFile(caseId, EVIDENCE.resolve("cases").resolve(caseId + ".json"));
    }

    private static String rawFile(String title, Path path) throws Exception {
        return "<details><summary>" + escape(title) + "</summary><pre class=\"raw\">" +
                escape(readIfPresent(path)) + "</pre></details>";
    }

    private static String readIfPresent(Path path) throws IOException {
        return Files.exists(path) ? new String(Files.readAllBytes(path), StandardCharsets.UTF_8) : "文件缺失: " + path;
    }

    private static String commandOutput(String... command) {
        try {
            Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            try (InputStream input = process.getInputStream()) {
                byte[] buffer = new byte[4096];
                int count;
                while ((count = input.read(buffer)) >= 0) output.write(buffer, 0, count);
            }
            int exit = process.waitFor();
            return "exit=" + exit + "\n" + new String(output.toByteArray(), StandardCharsets.UTF_8).trim();
        } catch (Exception error) {
            return "无法采集: " + error.getMessage();
        }
    }

    private static List<Path> listFiles(Path directory, String glob) throws IOException {
        List<Path> result = new ArrayList<Path>();
        if (!Files.isDirectory(directory)) return result;
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(directory, glob)) {
            for (Path path : stream) result.add(path);
        }
        Collections.sort(result);
        return result;
    }

    private static int intAttribute(Element element, String name) {
        String value = element.getAttribute(name);
        return value == null || value.isEmpty() ? 0 : Integer.parseInt(value);
    }

    private static String tabButton(String name, String label, boolean active) {
        return "<button type=\"button\" class=\"tab" + (active ? " active" : "") + "\" data-tab=\"" +
                name + "\">" + label + "</button>";
    }

    private static String renderMindMap(List<CaseResult> results) {
        int rowHeight = 34;
        int height = Math.max(480, results.size() * rowHeight + 40);
        StringBuilder svg = new StringBuilder();
        svg.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"1120\" height=\"").append(height).append("\" viewBox=\"0 0 1120 ").append(height).append("\">");
        int rootY = height / 2;
        svg.append(line(190, rootY, 300, rootY)).append(rect(20, rootY - 28, 170, 56, "root"))
                .append(svgText(105, rootY + 5, "API 通知系统结果验证", "root-label", "middle"));
        Map<String, List<CaseResult>> grouped = new LinkedHashMap<String, List<CaseResult>>();
        for (String category : CATEGORY_ORDER) grouped.put(category, new ArrayList<CaseResult>());
        for (CaseResult result : results) grouped.get(result.category).add(result);
        int y = 30;
        for (Map.Entry<String, List<CaseResult>> entry : grouped.entrySet()) {
            if (entry.getValue().isEmpty()) continue;
            int first = y;
            int last = y + (entry.getValue().size() - 1) * rowHeight;
            int categoryY = (first + last) / 2;
            svg.append(line(190, rootY, 300, categoryY)).append(rect(300, categoryY - 19, 190, 38, "node"))
                    .append(svgText(395, categoryY + 4, entry.getKey(), "label", "middle"));
            for (CaseResult result : entry.getValue()) {
                svg.append(line(490, categoryY, 570, y)).append("<a href=\"#case-").append(anchor(result.caseId)).append("\">")
                        .append(rect(570, y - 13, 360, 26, statusClass(result.status)))
                        .append(svgText(582, y + 4, result.caseId + "  " + result.status, "label", "start")).append("</a>");
                y += rowHeight;
            }
        }
        return svg.append("</svg>").toString();
    }

    private static void writeManifest() throws Exception {
        List<Path> files = new ArrayList<Path>();
        Files.walk(REPORT).filter(Files::isRegularFile)
                .filter(path -> !path.getFileName().toString().equals("artifact-manifest.sha256"))
                .forEach(files::add);
        Collections.sort(files);
        try (BufferedWriter writer = Files.newBufferedWriter(EVIDENCE.resolve("artifact-manifest.sha256"), StandardCharsets.UTF_8)) {
            for (Path file : files) {
                writer.write(sha256(file));
                writer.write("  ");
                writer.write(REPORT.relativize(file).toString());
                writer.newLine();
            }
        }
    }

    private static String sha256(Path file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] bytes = Files.readAllBytes(file);
        byte[] hashed = digest.digest(bytes);
        StringBuilder value = new StringBuilder();
        for (byte item : hashed) value.append(String.format("%02x", item & 0xff));
        return value.toString();
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isMissingNode() || value.isNull() ? "" : value.asText();
    }

    private static List<String> stringArray(JsonNode node) {
        List<String> values = new ArrayList<String>();
        if (node.isArray()) for (JsonNode item : node) values.add(item.asText());
        return values;
    }

    private static String pretty(JsonNode node) throws Exception {
        return node == null || node.isMissingNode() ? "无有效证据" : MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(node);
    }

    private static String escape(String value) {
        if (value == null) return "";
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    private static String anchor(String value) { return value.toLowerCase().replaceAll("[^a-z0-9-]", "-"); }
    private static String join(List<String> values) { return String.join(", ", values); }
    private static String statusClass(String status) { return "PASS".equals(status) ? "pass" : "FAIL".equals(status) ? "fail" : "incomplete"; }
    private static String card(String label, int value, String css) { return "<div class=\"card\"><div>" + label + "</div><div class=\"num " + css + "\">" + value + "</div></div>"; }
    private static String corner(String name, String handling, String caseId) { return "<tr><td>" + escape(name) + "</td><td>" + escape(handling) + "（<a href=\"#case-" + anchor(caseId) + "\">" + escape(caseId) + "</a>）</td></tr>"; }
    private static String line(int x1, int y1, int x2, int y2) { return "<line class=\"edge\" x1=\"" + x1 + "\" y1=\"" + y1 + "\" x2=\"" + x2 + "\" y2=\"" + y2 + "\"/>"; }
    private static String rect(int x, int y, int width, int height, String css) { return "<rect class=\"" + css + "\" x=\"" + x + "\" y=\"" + y + "\" width=\"" + width + "\" height=\"" + height + "\" rx=\"7\"/>"; }
    private static String svgText(int x, int y, String value, String css, String anchor) { return "<text class=\"" + css + "\" text-anchor=\"" + anchor + "\" x=\"" + x + "\" y=\"" + y + "\">" + escape(value) + "</text>"; }

    public static class CatalogCase {
        public String caseId;
        public String category;
        public boolean required;
    }

    private static final class Summary {
        private int total;
        private int passed;
        private int failed;
        private int incomplete;
        private String overall;
    }

    private static final class CaseResult {
        private final String caseId;
        private final String category;
        private final String status;
        private final String scenario;
        private final String given;
        private final String expected;
        private final JsonNode actual;
        private final List<String> requirementIds;
        private final String testLocation;
        private final String error;
        private final String evidenceFile;

        private CaseResult(String caseId, String category, String status, String scenario, String given,
                           String expected, JsonNode actual, List<String> requirementIds,
                           String testLocation, String error, String evidenceFile) {
            this.caseId = caseId; this.category = category; this.status = status; this.scenario = scenario;
            this.given = given; this.expected = expected; this.actual = actual;
            this.requirementIds = requirementIds; this.testLocation = testLocation;
            this.error = error; this.evidenceFile = evidenceFile;
        }

        private static CaseResult missing(CatalogCase item) {
            return new CaseResult(item.caseId, item.category, "INCOMPLETE", "", "", "必测 Case 应产生证据",
                    null, Collections.<String>emptyList(), "", "缺少 Case 证据文件",
                    EVIDENCE.resolve("cases").resolve(item.caseId + ".json").toString());
        }

        private static CaseResult invalid(CatalogCase item, String error) {
            return new CaseResult(item.caseId, item.category, "INCOMPLETE", "", "", "证据应完整且可解析",
                    null, Collections.<String>emptyList(), "", error,
                    EVIDENCE.resolve("cases").resolve(item.caseId + ".json").toString());
        }

        private String getCaseId() { return caseId; }
        private Map<String, Object> toMap() {
            Map<String, Object> value = new LinkedHashMap<String, Object>();
            value.put("caseId", caseId); value.put("category", category); value.put("result", status);
            value.put("scenario", scenario); value.put("given", given); value.put("expected", expected);
            value.put("actual", actual); value.put("requirementIds", requirementIds);
            value.put("testLocation", testLocation); value.put("error", error); value.put("evidenceFile", evidenceFile);
            return value;
        }
    }
}
