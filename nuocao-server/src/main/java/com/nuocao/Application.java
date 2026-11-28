package com.nuocao;


import com.nuocao.common.config.NuocaoConfig;
import com.nuocao.common.utils.StrFormatUtils;
import com.nuocao.common.utils.license.LicenseVerifyUtils;
import com.nuocao.core.aot.NativeJndiDnsSupport;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Get;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.scheduling.annotation.EnableAsync;

/**
 * 启动类

 */
@Slf4j
@Controller
@EnableAsync
public class Application {

    /**
     * 主启动函数
     */
    public static void main(String[] args) {
        if ("runtime".equals(System.getProperty("org.graalvm.nativeimage.imagecode"))) {
            //native 镜像下必须关闭 netty 的 Unsafe：jctools 的引用数组步长是在构建期
            //按宿主 JVM 的压缩指针（4 字节）算好并固化进镜像的，而镜像内引用是 8 字节，
            //按该步长读写对象数组会越过元素边界把堆写坏，表现为启动后 GC 扫描时段错误退出
            System.setProperty("io.netty.noUnsafe", "true");
        }

        //native 镜像下接管 JNDI DNS，避免 netty 探测系统 DNS 时崩溃
        NativeJndiDnsSupport.install();

        //验证授权
        Solon.start(Application.class, args, app->{
            LicenseVerifyUtils.verify();
        });
        log.info(">>> {}", Application.class.getSimpleName().toUpperCase() + " STARTING SUCCESS");
       // CommonCryptogramUtils.generateSm4keyIv();
       // CommonCryptogramUtils.generateSmKeyPairHex();
       // String ens=CommonCryptogramUtils.doSm2Encrypt("1234");
       // String des = CommonCryptogramUtils.doSm2Decrypt(ens);
    }

    /**
     * 首页
     **/
    @Get@Post
    @Mapping("/")
    public String index() {
        return StrFormatUtils.doFormat("Welcome to {},version:{}", NuocaoConfig.getName(),NuocaoConfig.getVersion());
    }
}
