package com.nuocao.core.config;

import org.noear.solon.Solon;
import org.noear.solon.annotation.Configuration;
import org.noear.solon.annotation.Init;
import org.noear.solon.core.convert.Converter;
import org.noear.solon.core.event.AppLoadEndEvent;
import org.noear.solon.core.handle.EntityConverterToRender;
import org.noear.solon.serialization.EntityStringSerializer;
import org.noear.solon.serialization.snack4.Snack4EntityConverter;
import org.noear.solon.serialization.snack4.Snack4StringSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.text.SimpleDateFormat;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Date;
import java.util.TimeZone;

/**
 * 手动应用 solon.serialization.json 配置（dateAsFormat / longAsString 等）。
 *
 * <p>背景：native（AOT）镜像下，Snack4 序列化插件启动时调用
 * {@code ctx.cfg().toBean("solon.serialization.json", JsonProps.class)} 把配置绑定到
 * {@code org.noear.solon.serialization.prop.JsonProps} 这个<strong>库类</strong>上。
 * 由于该库类的字段反射未在 native 镜像中注册，绑定静默失败，插件回退到默认 JsonProps
 * （dateAsTicks=true、其余为 false），导致：</p>
 * <ul>
 *   <li>LocalDateTime 序列化为数组 [y,m,d,h,m,s]，前端回提时无法反序列化，
 *       抛出 StatusException(400)（对应空 body 的 400 响应）；</li>
 *   <li>Long 不转字符串输出，与 JVM 行为不一致。</li>
 * </ul>
 *
 * <p>这里不依赖 toBean，直接从 {@link Solon#cfg()} 读取原始配置值，给已注册的
 * {@link EntityStringSerializer} 显式注册日期 / Long 编码器，使 native 与 JVM 行为一致。
 * JVM 下 toBean 已生效，此处重复添加相同编码器，幂等无害。</p>
 */
@Configuration
public class SerializationJsonConfigure {

    private static final Logger log = LoggerFactory.getLogger(SerializationJsonConfigure.class);

    @Init
    public void applyJsonSerializationProps() {
        // 插件（SerializationSnack4Plugin）会在 @Init 之后新建并注册序列化器实例，
        // 因此必须等到应用加载完成（插件已全部启动）再补配置，否则会被覆盖。
        Solon.app().onEvent(AppLoadEndEvent.class, e -> doApply());
    }

    private void doApply() {
        try {
            EntityStringSerializer serializer = Solon.context().getBean(EntityStringSerializer.class);
            if (serializer == null) {
                log.warn("[SerializationJsonConfigure] EntityStringSerializer bean not found, skip");
                return;
            }

            String dateFormat = Solon.cfg().get("solon.serialization.json.dateAsFormat");
            String timeZone = Solon.cfg().get("solon.serialization.json.dateAsTimeZone");
            boolean longAsString = Boolean.parseBoolean(
                    Solon.cfg().get("solon.serialization.json.longAsString", "false"));

            log.info("[SerializationJsonConfigure] apply dateAsFormat={}, dateAsTimeZone={}, longAsString={}, serializer={}",
                    dateFormat, timeZone, longAsString, serializer);

            if (dateFormat != null && !dateFormat.isEmpty()) {
                DateTimeFormatter dtf = DateTimeFormatter.ofPattern(dateFormat);
                if (timeZone != null && !timeZone.isEmpty()) {
                    dtf = dtf.withZone(ZoneId.of(timeZone));
                }
                final DateTimeFormatter fmt = dtf;
                final String fmtStr = dateFormat;
                final TimeZone tz = (timeZone != null && !timeZone.isEmpty())
                        ? TimeZone.getTimeZone(ZoneId.of(timeZone)) : null;

                Converter<Date, Object> dateConv = v -> formatDate(v, fmtStr, tz);
                Converter<java.sql.Timestamp, Object> tsConv = v -> formatDate(v, fmtStr, tz);

                serializer.addEncoder(LocalDateTime.class,
                        (Converter<LocalDateTime, Object>) v -> v == null ? null : v.format(fmt));
                serializer.addEncoder(LocalDate.class,
                        (Converter<LocalDate, Object>) v -> v == null ? null : v.atStartOfDay().format(fmt));
                serializer.addEncoder(Date.class, dateConv);
                serializer.addEncoder(java.sql.Timestamp.class, tsConv);
                serializer.addEncoder(ZonedDateTime.class,
                        (Converter<ZonedDateTime, Object>) v -> v == null ? null : v.format(fmt));
                serializer.addEncoder(OffsetDateTime.class,
                        (Converter<OffsetDateTime, Object>) v -> v == null ? null : v.format(fmt));
            }

            if (longAsString) {
                serializer.addEncoder(Long.class,
                        (Converter<Long, Object>) v -> v == null ? null : String.valueOf(v));
                serializer.addEncoder(long.class,
                        (Converter<Long, Object>) v -> String.valueOf(v));
            }

            // HTTP 响应实际走的是 RenderManager 里的实体转换渲染（@json），
            // 与 SerializerManager 是两套对象；这里直接把它替换为使用已配置实例的转换器。
            if (serializer instanceof Snack4StringSerializer) {
                Solon.app().renders().register("@json",
                        new EntityConverterToRender(new Snack4EntityConverter((Snack4StringSerializer) serializer)));
            } else {
                log.warn("[SerializationJsonConfigure] serializer is not Snack4StringSerializer, skip render replace");
            }

            // 确保序列化管理器也使用这个已配置的实例
            Solon.app().serializers().register("@json", serializer);
        } catch (Throwable t) {
            // 配置失败不应阻断应用启动，仅记录日志
            log.error("[SerializationJsonConfigure] apply failed", t);
        }
    }

    private String formatDate(Date v, String fmtStr, TimeZone tz) {
        if (v == null) {
            return null;
        }
        SimpleDateFormat sdf = new SimpleDateFormat(fmtStr);
        if (tz != null) {
            sdf.setTimeZone(tz);
        }
        return sdf.format(v);
    }
}
