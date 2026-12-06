package com.xcw.picturebackend.config;

import lombok.extern.slf4j.Slf4j;

import javax.servlet.ReadListener;
import javax.servlet.ServletInputStream;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletRequestWrapper;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/**
 * 包装请求，使 InputStream 可以重复读取
 *
 * <p>实现要点：请求体以 <b>字节数组</b> 原样缓存，不做「解码成 String 再编码回字节」的往返。
 *
 * <p>历史问题（勿回退）：旧实现用 {@code new InputStreamReader(inputStream)} 和
 * {@code body.getBytes()}，两处都没指定字符集，于是取 JVM 默认字符集
 * （{@code file.encoding}）。在默认字符集不是 UTF-8 的机器上（例如 Windows 中文环境
 * 默认 GBK），UTF-8 的中文请求体会被按 GBK 解码成乱码，再按 GBK 编回字节时
 * 无法映射的字符变成 {@code '?'}(0x3f)，最终 Jackson 按 UTF-8 解析时抛
 * {@code Invalid UTF-8 middle byte 0x3f}，被全局异常处理器兜成「系统错误」。
 * 由于 {@link HttpRequestWrapperFilter} 会包装所有 {@code application/json} 请求，
 * 该缺陷会让「任何请求体带非 ASCII 字符的接口」在此类机器上全部失败。
 * 线上 Linux 默认 UTF-8，往返无损，所以只在开发机暴露。
 *
 * @author pine
 */
@Slf4j
public class RequestWrapper extends HttpServletRequestWrapper {

    /** 请求体原始字节，保证 getInputStream() 与上游读到的完全一致 */
    private final byte[] body;

    /** 仅用于把字节解码成文本（getBody / getReader），不参与字节的存取 */
    private final Charset charset;

    public RequestWrapper(HttpServletRequest request) {
        super(request);
        this.charset = resolveCharset(request);
        byte[] bytes = new byte[0];
        try (InputStream inputStream = request.getInputStream()) {
            bytes = inputStream.readAllBytes();
        } catch (IOException e) {
            log.warn("读取请求体失败，按空请求体处理: {}", e.getMessage());
        }
        this.body = bytes;
    }

    /**
     * 取请求声明的字符集；未声明时按 UTF-8 处理。
     * JSON 规范（RFC 8259）要求使用 UTF-8，因此 UTF-8 是安全的默认值，
     * 关键是<b>不能</b>回落到 JVM 默认字符集。
     */
    private static Charset resolveCharset(HttpServletRequest request) {
        String encoding = request.getCharacterEncoding();
        if (encoding != null && !encoding.isBlank()) {
            try {
                // UnsupportedCharsetException / IllegalCharsetNameException 都是
                // IllegalArgumentException 的子类，捕获父类即可
                return Charset.forName(encoding.trim());
            } catch (IllegalArgumentException e) {
                log.warn("请求声明的字符集无法识别，回落到 UTF-8: {}", encoding);
            }
        }
        return StandardCharsets.UTF_8;
    }

    @Override
    public ServletInputStream getInputStream() {
        final ByteArrayInputStream byteArrayInputStream = new ByteArrayInputStream(body);
        return new ServletInputStream() {
            @Override
            public boolean isFinished() {
                return byteArrayInputStream.available() == 0;
            }

            @Override
            public boolean isReady() {
                return true;
            }

            @Override
            public void setReadListener(ReadListener readListener) {
                // 仅支持同步读取，异步场景未使用
            }

            @Override
            public int read() {
                return byteArrayInputStream.read();
            }

            @Override
            public int available() {
                return byteArrayInputStream.available();
            }
        };
    }

    @Override
    public BufferedReader getReader() {
        return new BufferedReader(new InputStreamReader(this.getInputStream(), charset));
    }

    /**
     * 请求体的文本形式。签名校验（RequestSignatureService）用它计算 body 摘要，
     * 需与前端对同一段 JSON 文本按 UTF-8 计算的 sha256 一致。
     */
    public String getBody() {
        return new String(body, charset);
    }

}
