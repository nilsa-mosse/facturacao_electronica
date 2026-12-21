package ao.co.hzconsultoria.efacturacao.service;

import ao.co.hzconsultoria.efacturacao.dto.AgtResponse;
import ao.co.hzconsultoria.efacturacao.model.Fatura;
import ao.co.hzconsultoria.efacturacao.model.Carrinho;
import ao.co.hzconsultoria.efacturacao.model.Compra;
import ao.co.hzconsultoria.efacturacao.model.Empresa;
import ao.co.hzconsultoria.efacturacao.model.ConfiguracaoEmpresa;
import ao.co.hzconsultoria.efacturacao.model.ConfiguracaoSistemaEntity;
import ao.co.hzconsultoria.efacturacao.repository.EmpresaRepository;
import ao.co.hzconsultoria.efacturacao.repository.FaturaRepository;
import ao.co.hzconsultoria.efacturacao.repository.ConfiguracaoEmpresaRepository;
import ao.co.hzconsultoria.efacturacao.repository.ConfiguracaoSistemaRepository;
import ao.co.hzconsultoria.efacturacao.model.ConfiguracaoAGT;
import ao.co.hzconsultoria.efacturacao.model.Devolucao;
import ao.co.hzconsultoria.efacturacao.model.ItemDevolucao;
import ao.co.hzconsultoria.efacturacao.repository.ConfiguracaoAGTRepository;
import ao.co.hzconsultoria.efacturacao.repository.DevolucaoRepository;
import ao.co.hzconsultoria.efacturacao.repository.CompraRepository;

import com.lowagie.text.*;
import com.lowagie.text.pdf.PdfWriter;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.Font;
import com.lowagie.text.FontFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.DecimalFormat;
import java.text.SimpleDateFormat;
import java.security.*;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import java.util.Date;
import java.util.Calendar;
import java.util.Locale;
import java.util.Map;
import org.springframework.context.i18n.LocaleContextHolder;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.common.BitMatrix;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;

@Service
public class FaturaService {

    private static final Logger log = LoggerFactory.getLogger(FaturaService.class);

    @Autowired
    private FaturaRepository faturaRepository;

    @Autowired
    private AgtService agtService;

    @Autowired
    private EmpresaRepository empresaRepository;

    @Autowired
    private ConfiguracaoEmpresaService configuracaoEmpresaService;

    @Autowired
    private ConfiguracaoEmpresaRepository configuracaoEmpresaRepository;

    @Autowired
    private ConfiguracaoSistemaRepository configuracaoSistemaRepository;

    @Autowired
    private ConfiguracaoAGTRepository configuracaoAGTRepository;

    @Autowired
    private DevolucaoRepository devolucaoRepository;

    @Autowired
    private CompraRepository compraRepository;

    @Autowired
    private DynamicMailService dynamicMailService;

    @Autowired
    private PdfTranslationService pdfTranslation;

    @Value("${app.upload.logo.dir:./uploads/logo/}")
    private String logoUploadDir;

    public Fatura emitirFatura(Compra compra) {
        return emitirDocumento(compra, "FT");
    }

    public Fatura emitirNotaCredito(Devolucao devolucao) {
        return emitirNota(devolucao, "NC");
    }

    public Fatura emitirNota(Devolucao devolucao, String tipoNota) {
        Fatura fatura = new Fatura();
        fatura.setEmpresa(devolucao.getEmpresa());
        fatura.setTipoDocumento(tipoNota);

        // Numeração Sequencial NC ou ND
        Calendar cal = Calendar.getInstance();
        int ano = cal.get(Calendar.YEAR);
        long count = faturaRepository.countByTypeAndYear(tipoNota, ano, fatura.getEmpresa().getId()) + 1;
        String numeroNota = tipoNota + " " + ano + "/" + count;

        fatura.setNumeroFatura(numeroNota);
        fatura.setDataEmissao(new Date());
        fatura.setSystemEntryDate(new Date());
        fatura.setInvoiceStatus("N");

        // Totais
        fatura.setTotal(devolucao.getTotal() + (devolucao.getIva() != null ? devolucao.getIva() : 0.0));
        fatura.setIva(devolucao.getIva() != null ? devolucao.getIva() : 0.0);

        // Link com a transação original via Compra (se existir)
        if (devolucao.getFatura() != null) {
            fatura.setCompra(devolucao.getFatura().getCompra());
        }

        // Assinatura RSA
        ConfiguracaoSistemaEntity configSistema = configuracaoSistemaRepository.findById(1L)
                .orElse(new ConfiguracaoSistemaEntity());
        Fatura ultimaNota = faturaRepository.findLastByType(tipoNota, fatura.getEmpresa().getId());
        fatura.setPreviousHash((ultimaNota != null) ? ultimaNota.getHash() : "");
        fatura.setHashControl(String.valueOf(configSistema.getAgtChaveVersao()));

        String dadosAssinar = montarStringAssinatura(fatura);
        String assinatura = assinarRSA(dadosAssinar, configSistema.getAgtPrivateKey());
        fatura.setHash(assinatura);

        fatura.setEnviadaAGT(false);
        fatura.setStatus("PENDENTE");

        Fatura faturaSalva = faturaRepository.save(fatura);
        faturaSalva = processarEnvioAGT(faturaSalva);

        return faturaSalva;
    }

    /**
     * Emite um recibo (Factura-Recibo - FR) representando um pagamento.
     * Este método gera uma fatura do tipo FR com o montante fornecido (sem
     * recalcular itens)
     * e executa a assinatura/ envio AGT e geração de PDF.
     */
    public Fatura emitirReciboPagamento(Compra compra, double montantePago) {
        Fatura fatura = new Fatura();
        fatura.setCompra(compra);
        if (compra != null && compra.getEmpresa() != null) {
            fatura.setEmpresa(compra.getEmpresa());
        }
        fatura.setTipoDocumento("FR");

        // Numeração sequencial
        java.util.Calendar cal = java.util.Calendar.getInstance();
        int ano = cal.get(java.util.Calendar.YEAR);
        long count = faturaRepository.countByTypeAndYear("FR", ano, fatura.getEmpresa().getId()) + 1;
        String numeroFatura = "FR " + ano + "/" + count;
        fatura.setNumeroFatura(numeroFatura);

        fatura.setDataEmissao(new java.util.Date());
        fatura.setSystemEntryDate(new java.util.Date());
        fatura.setInvoiceStatus("N");

        // Totais: tratamos o recibo como pagamento sem IVA (valor recebido)
        fatura.setTotal(montantePago);
        fatura.setIva(0.0);

        // Assinatura RSA
        ConfiguracaoSistemaEntity configSistema = configuracaoSistemaRepository.findById(1L)
                .orElse(new ConfiguracaoSistemaEntity());
        Fatura ultimaFatura = faturaRepository.findLastByType("FR", fatura.getEmpresa().getId());
        String hashAnterior = (ultimaFatura != null) ? ultimaFatura.getHash() : "";
        fatura.setPreviousHash(hashAnterior);
        fatura.setHashControl(String.valueOf(configSistema.getAgtChaveVersao()));

        String dadosAssinar = montarStringAssinatura(fatura);
        String assinatura = assinarRSA(dadosAssinar, configSistema.getAgtPrivateKey());
        fatura.setHash(assinatura);

        fatura.setEnviadaAGT(false);
        fatura.setStatus("PENDENTE");

        Fatura faturaSalva = faturaRepository.saveAndFlush(fatura);
        // Enviar a AGT (FR deve ser comunicado)
        faturaSalva = processarEnvioAGT(faturaSalva);
        faturaSalva = faturaRepository.saveAndFlush(faturaSalva);
        gerarPdfFatura(faturaSalva, LocaleContextHolder.getLocale());
        return faturaSalva;
    }

    /**
     * Emite um Recibo Autónomo (RC) para quitação/liquidação de Fatura a Crédito (FT).
     */
    public Fatura emitirReciboAutonomoRC(Fatura faturaFT, Double valorPago, String formaPagamento, String observacoes) {
        Fatura recibo = new Fatura();
        recibo.setFaturaReferencia(faturaFT);
        recibo.setCompra(faturaFT != null ? faturaFT.getCompra() : null);
        if (faturaFT != null && faturaFT.getEmpresa() != null) {
            recibo.setEmpresa(faturaFT.getEmpresa());
        } else {
            Long empId = ao.co.hzconsultoria.efacturacao.security.SecurityUtils.getCurrentEmpresaId();
            if (empId != null) recibo.setEmpresa(empresaRepository.findById(empId).orElse(null));
        }
        recibo.setTipoDocumento("RC");
        recibo.setFormaPagamento(formaPagamento != null ? formaPagamento : "MULTICAIXA");
        recibo.setObservacoes(observacoes);

        Calendar cal = Calendar.getInstance();
        int ano = cal.get(Calendar.YEAR);
        Long empId = recibo.getEmpresa() != null ? recibo.getEmpresa().getId() : 1L;
        long count = faturaRepository.countByTypeAndYear("RC", ano, empId) + 1;
        recibo.setNumeroFatura("RC " + ano + "/" + count);

        recibo.setDataEmissao(new Date());
        recibo.setSystemEntryDate(new Date());
        recibo.setInvoiceStatus("N");
        recibo.setTotal(valorPago);
        recibo.setIva(0.0);
        recibo.setValorPago(valorPago);
        recibo.setValorEmAberto(0.0);

        // Assinatura RSA
        ConfiguracaoSistemaEntity configSistema = configuracaoSistemaRepository.findById(1L)
                .orElse(new ConfiguracaoSistemaEntity());
        Fatura ultimoRecibo = faturaRepository.findLastByType("RC", empId);
        recibo.setPreviousHash((ultimoRecibo != null) ? ultimoRecibo.getHash() : "");
        recibo.setHashControl(String.valueOf(configSistema.getAgtChaveVersao()));

        String dadosAssinar = montarStringAssinatura(recibo);
        String assinatura = assinarRSA(dadosAssinar, configSistema.getAgtPrivateKey());
        recibo.setHash(assinatura);

        recibo.setEnviadaAGT(false);
        recibo.setStatus("PENDENTE");

        Fatura reciboSalvo = faturaRepository.saveAndFlush(recibo);
        reciboSalvo = processarEnvioAGT(reciboSalvo);
        reciboSalvo = faturaRepository.saveAndFlush(reciboSalvo);

        // Atualizar a fatura a crédito original (FT)
        if (faturaFT != null) {
            double novoValorPago = (faturaFT.getValorPago() != null ? faturaFT.getValorPago() : 0.0) + valorPago;
            double totalFT = faturaFT.getTotal() != null ? faturaFT.getTotal() : 0.0;
            double emAberto = Math.max(0.0, totalFT - novoValorPago);
            faturaFT.setValorPago(novoValorPago);
            faturaFT.setValorEmAberto(emAberto);
            if (emAberto <= 0.01) {
                faturaFT.setStatus("PAGA");
            } else {
                faturaFT.setStatus("PARCIALMENTE_PAGA");
            }
            faturaRepository.save(faturaFT);
        }

        gerarPdfReciboPagamentoRC(reciboSalvo, LocaleContextHolder.getLocale());
        return reciboSalvo;
    }

    /**
     * Emite uma Fatura de Auto-faturação (AF) nos termos do Art. 9º do Decreto Presidencial 312/18.
     */
    public Fatura emitirAutofaturacao(Compra compra, Double percentualRetencao, String observacoes) {
        Fatura fatura = new Fatura();
        fatura.setCompra(compra);
        if (compra != null && compra.getEmpresa() != null) {
            fatura.setEmpresa(compra.getEmpresa());
        }
        fatura.setTipoDocumento("AF");
        fatura.setInvoiceStatus("S"); // Auto-faturação perante a AGT / SAF-T
        fatura.setObservacoes(observacoes);

        Calendar cal = Calendar.getInstance();
        int ano = cal.get(Calendar.YEAR);
        Long empId = fatura.getEmpresa() != null ? fatura.getEmpresa().getId() : 1L;
        long count = faturaRepository.countByTypeAndYear("AF", ano, empId) + 1;
        fatura.setNumeroFatura("AF " + ano + "/" + count);

        fatura.setDataEmissao(new Date());
        fatura.setSystemEntryDate(new Date());

        double totalCompra = compra != null && compra.getTotal() != null ? compra.getTotal() : 0.0;
        double ivaCompra = 0.0; // AF não tem IVA — sujeito a retenção na fonte
        double percRet = percentualRetencao != null ? percentualRetencao : 6.5; // Ex.: Retenção padrão 6.5%
        double retencao = totalCompra * (percRet / 100.0);

        fatura.setTotal(totalCompra);
        fatura.setIva(ivaCompra);
        fatura.setValorRetencao(retencao);
        fatura.setValorPago(totalCompra - retencao);
        fatura.setValorEmAberto(0.0);
        fatura.setStatus("PAGA");

        // Assinatura RSA
        ConfiguracaoSistemaEntity configSistema = configuracaoSistemaRepository.findById(1L)
                .orElse(new ConfiguracaoSistemaEntity());
        Fatura ultimaAF = faturaRepository.findLastByType("AF", empId);
        fatura.setPreviousHash((ultimaAF != null) ? ultimaAF.getHash() : "");
        fatura.setHashControl(String.valueOf(configSistema.getAgtChaveVersao()));

        String dadosAssinar = montarStringAssinatura(fatura);
        String assinatura = assinarRSA(dadosAssinar, configSistema.getAgtPrivateKey());
        fatura.setHash(assinatura);

        fatura.setEnviadaAGT(false);
        fatura.setStatus("PENDENTE");

        Fatura faturaSalva = faturaRepository.saveAndFlush(fatura);
        faturaSalva = processarEnvioAGT(faturaSalva);
        faturaSalva = faturaRepository.saveAndFlush(faturaSalva);

        gerarPdfAutofaturacaoAF(faturaSalva, LocaleContextHolder.getLocale());
        return faturaSalva;
    }

    public Fatura emitirProforma(Compra compra) {
        return emitirDocumento(compra, "FP");
    }

    public Fatura emitirDocumento(Compra compra, String tipo) {
        Fatura fatura = new Fatura();
        fatura.setCompra(compra);
        if (compra != null && compra.getEmpresa() != null) {
            fatura.setEmpresa(compra.getEmpresa());
        }
        // Fallback: if empresa still null, resolve from current security context
        if (fatura.getEmpresa() == null) {
            Long empresaIdCtx = ao.co.hzconsultoria.efacturacao.security.SecurityUtils.getCurrentEmpresaId();
            if (empresaIdCtx != null) {
                empresaRepository.findById(empresaIdCtx).ifPresent(fatura::setEmpresa);
            }
            if (fatura.getEmpresa() == null) {
                // Last resort: pick the first empresa available
                empresaRepository.findAll().stream().findFirst().ifPresent(fatura::setEmpresa);
            }
            if (fatura.getEmpresa() == null) {
                throw new IllegalStateException("Não foi possível determinar a empresa para emissão do documento. Verifique a sua sessão ou configuração.");
            }
        }
        if (compra != null && compra.getEmpresa() == null) {
            compra.setEmpresa(fatura.getEmpresa());
        }
        fatura.setTipoDocumento(tipo);

        // Numeração Sequencial (AGT): CODE YEAR/COUNT
        Calendar cal = Calendar.getInstance();
        int ano = cal.get(Calendar.YEAR);
        long count = faturaRepository.countByTypeAndYear(tipo, ano, fatura.getEmpresa().getId()) + 1;
        String numeroFatura = tipo + " " + ano + "/" + count;

        fatura.setNumeroFatura(numeroFatura);
        fatura.setDataEmissao(new Date());
        fatura.setSystemEntryDate(new Date());
        fatura.setInvoiceStatus("N");
        // Calcular totais e IVA
        double totalSemImposto = 0;
        double valorIva = 0;
        java.util.List<ao.co.hzconsultoria.efacturacao.model.ItemCompra> itens = (compra != null && compra.getItens() != null)
                ? compra.getItens()
                : java.util.Collections.emptyList();
        for (ao.co.hzconsultoria.efacturacao.model.ItemCompra item : itens) {
            double subtotal = item.getSubtotal() != null ? item.getSubtotal() : 0.0;
            totalSemImposto += subtotal;
            if (item.getIva() != null) {
                valorIva += item.getIva();
            } else if (item.getIvaPercentual() != null) {
                valorIva += subtotal * (item.getIvaPercentual() / 100);
            } else {
                valorIva += subtotal * 0.14; // Fallback
            }
        }

        double desconto = (compra != null && compra.getDesconto() != null) ? compra.getDesconto() : 0.0;
        fatura.setDesconto(desconto);
        if (compra != null && compra.getDescontoPercentual() != null) {
            fatura.setDescontoPercentual(compra.getDescontoPercentual());
        }

        double comissao = (compra != null && compra.getComissaoMulticaixa() != null) ? compra.getComissaoMulticaixa() : 0.0;
        double totalFinal = Math.max(0.0, (totalSemImposto - desconto) + valorIva) - comissao;

        fatura.setTotal(totalFinal);
        fatura.setIva(valorIva);

        // --- Lógica de Assinatura AGT (RSA) ---
        ConfiguracaoSistemaEntity configSistema = configuracaoSistemaRepository.findById(1L)
                .orElse(new ConfiguracaoSistemaEntity());
        Fatura ultimaFatura = faturaRepository.findLastByType(tipo, fatura.getEmpresa().getId());
        String hashAnterior = (ultimaFatura != null) ? ultimaFatura.getHash() : "";
        fatura.setPreviousHash(hashAnterior);
        fatura.setHashControl(String.valueOf(configSistema.getAgtChaveVersao()));

        String dadosAssinar = montarStringAssinatura(fatura);
        String assinatura = assinarRSA(dadosAssinar, configSistema.getAgtPrivateKey());
        fatura.setHash(assinatura);

        // Guardar fatura antes de enviar (para ter ID gerado)
        fatura.setEnviadaAGT(false);
        fatura.setStatus("PENDENTE");
        Fatura faturaSalva = faturaRepository.saveAndFlush(fatura);

        if (!"FP".equals(tipo)) {
            faturaSalva = processarEnvioAGT(faturaSalva);
        } else {
            faturaSalva.setStatus("EMITIDA");
            log.info("Pró-forma {} emitida com sucesso.", numeroFatura);
        }

        // Actualizar estado final na BD
        faturaSalva = faturaRepository.saveAndFlush(faturaSalva);
        gerarPdfFatura(faturaSalva, LocaleContextHolder.getLocale());
        return faturaSalva;
    }

    private Fatura processarEnvioAGT(Fatura fatura) {
        // Gerar e imprimir o JSON AGT na consola independentemente do modo de envio
        try {
            agtService.imprimirJsonAgt(fatura);
        } catch (Exception e) {
            log.warn("Erro ao imprimir JSON AGT no log: {}", e.getMessage());
        }

        boolean podeEnviar = true;
        String motivoNaoEnvio = "";
        java.util.List<ConfiguracaoAGT> configsAgt = configuracaoAGTRepository.findAll();
        ConfiguracaoAGT configAgt = null;

        if (!configsAgt.isEmpty()) {
            configAgt = configsAgt.get(0);
            if (!configAgt.isEnvioAgtAtivo()) {
                podeEnviar = false;
                motivoNaoEnvio = "Envio automático para AGT desactivado globalmente.";
            } else if (configAgt.getLimiteDocumentosDiarios() != null && configAgt.getLimiteDocumentosDiarios() > 0) {
                java.time.LocalDate hoje = java.time.LocalDate.now();
                if (configAgt.getDataUltimoEnvio() == null || !configAgt.getDataUltimoEnvio().equals(hoje)) {
                    configAgt.setDataUltimoEnvio(hoje);
                    configAgt.setDocumentosEnviadosHoje(0);
                }
                if (configAgt.getDocumentosEnviadosHoje() >= configAgt.getLimiteDocumentosDiarios()) {
                    podeEnviar = false;
                    motivoNaoEnvio = "Limite diário de envio para AGT atingido ("
                            + configAgt.getLimiteDocumentosDiarios() + " docs).";
                }
            }
        }

        if (podeEnviar) {
            try {
                AgtResponse agtResponse = agtService.enviarFatura(fatura);
                if (agtResponse.isSucesso()) {
                    fatura.setEnviadaAGT(true);
                    fatura.setStatus(agtResponse.getStatus() != null ? agtResponse.getStatus() : "VALIDADA");
                    fatura.setCodigoAgt(agtResponse.getCodigoAgt());
                    log.info("{} {} enviada e validada pela AGT. Código: {}",
                            fatura.getTipoDocumento(), fatura.getNumeroFatura(), agtResponse.getCodigoAgt());

                    if (configAgt != null && configAgt.getLimiteDocumentosDiarios() != null
                            && configAgt.getLimiteDocumentosDiarios() > 0) {
                        configAgt.setDocumentosEnviadosHoje(configAgt.getDocumentosEnviadosHoje() + 1);
                        configuracaoAGTRepository.save(configAgt);
                    }
                } else {
                    fatura.setEnviadaAGT(false);
                    fatura.setStatus("FALHA_ENVIO");
                    fatura.setCodigoAgt("ERRO: " + agtResponse.getMensagem());
                    log.warn("Falha no envio da {} {} para AGT: {}",
                            fatura.getTipoDocumento(), fatura.getNumeroFatura(), agtResponse.getMensagem());
                }
            } catch (Exception e) {
                fatura.setStatus("FALHA_ENVIO");
                log.error("Erro crítico ao enviar {} {} para AGT: {}",
                        fatura.getTipoDocumento(), fatura.getNumeroFatura(), e.getMessage());
            }
        } else {
            fatura.setEnviadaAGT(false);
            fatura.setStatus("EMITIDA_OFFLINE");
            log.info("O documento {} não foi enviado para a AGT. Motivo: {}",
                    fatura.getNumeroFatura(), motivoNaoEnvio);
        }
        return fatura;
    }

    public Fatura reenviarFatura(Long id) {
        Fatura fatura = faturaRepository.findById(id).orElseThrow(() -> new RuntimeException("Fatura não encontrada"));
        Fatura processada = processarEnvioAGT(fatura);
        processada = faturaRepository.save(processada);
        if (processada.isEnviadaAGT()) {
            gerarPdfFatura(processada, LocaleContextHolder.getLocale());
        }
        return processada;
    }

    private String montarStringAssinatura(Fatura f) {
        // Formato: InvoiceDate;SystemEntryDate;InvoiceNo;GrossTotal;HashControl
        SimpleDateFormat sdfDate = new SimpleDateFormat("yyyy-MM-dd");
        SimpleDateFormat sdfTime = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss");
        DecimalFormat df = new DecimalFormat("0.00");

        Date dataEmissao = f.getDataEmissao() != null ? f.getDataEmissao() : new Date();
        Date systemEntryDate = f.getSystemEntryDate() != null ? f.getSystemEntryDate() : new Date();
        String numFat = f.getNumeroFatura() != null ? f.getNumeroFatura() : "";
        double total = f.getTotal() != null ? f.getTotal() : 0.0;

        return sdfDate.format(dataEmissao) + ";" +
                sdfTime.format(systemEntryDate) + ";" +
                numFat + ";" +
                df.format(total).replace(",", ".") + ";" +
                (f.getPreviousHash() != null ? f.getPreviousHash() : "");
    }

    private String assinarRSA(String dados, String privateKeyPem) {
        if (privateKeyPem == null || privateKeyPem.trim().isEmpty()) {
            log.warn("Chave privada RSA não configurada. Usando hash SHA-256 como fallback temporário.");
            return gerarHash(dados);
        }
        try {
            return ao.co.hzconsultoria.efacturacao.util.RsaKeyUtil.assinar(dados, privateKeyPem);
        } catch (Exception e) {
            log.error("Erro ao assinar com RSA 2048: {}", e.getMessage());
            return gerarHash(dados);
        }
    }

    private String gerarHash(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hashBytes = md.digest(input.getBytes());
            StringBuilder sb = new StringBuilder();
            for (byte b : hashBytes) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("Erro ao gerar hash SHA-256", e);
        }
    }

    public void gerarPdfFatura(Fatura fatura) {
        gerarPdfFatura(fatura, LocaleContextHolder.getLocale());
    }

    public void gerarPdfReciboPagamentoRC(Fatura fatura, Locale locale) {
        gerarPdfFatura(fatura, locale);
    }

    public void gerarPdfAutofaturacaoAF(Fatura fatura, Locale locale) {
        gerarPdfFatura(fatura, locale);
    }

    public void gerarPdfFatura(Fatura fatura, Locale locale) {
        try {
            // Salva em ./uploads/faturas (pasta externa, acessível via /uploads/faturas/**)
            File dir = new File("./uploads/faturas");
            if (!dir.exists())
                dir.mkdirs();

            String filePath = "./uploads/faturas/" + fatura.getNumeroFatura() + ".pdf";

            log.info("Iniciando geração de PDF para fatura {} -> {}", fatura.getNumeroFatura(), filePath);
            gerarPdf(filePath, fatura, locale);
            log.info("PDF da fatura gerado em: {}", filePath);
        } catch (Exception e) {
            log.error("Erro ao gerar PDF da fatura: {}", e.getMessage());
            e.printStackTrace();
        }
    }

    private void gerarPdf(String filePath, Fatura fatura, Locale locale) throws Exception {
        // Use a temp file and then move it into place to avoid partially-written files
        // being served
        Path finalPath = Paths.get(filePath).toAbsolutePath().normalize();
        Path tempPath = Paths.get(filePath + ".tmp").toAbsolutePath().normalize();

        // Ensure parent exists
        if (finalPath.getParent() != null)
            Files.createDirectories(finalPath.getParent());

        Document doc = new Document(PageSize.A4, 40, 40, 40, 40);
        // Use try-with-resources for FileOutputStream to ensure it's closed
        try (FileOutputStream fos = new FileOutputStream(tempPath.toFile())) {
            com.lowagie.text.pdf.PdfWriter writer = com.lowagie.text.pdf.PdfWriter.getInstance(doc, fos);
            try {
                doc.open();

                // Dados da Empresa (Dinâmico)
                Empresa configEmpresa = fatura.getEmpresa();
                if (configEmpresa == null && fatura.getCompra() != null) {
                    configEmpresa = fatura.getCompra().getEmpresa();
                }

                if (configEmpresa == null) {
                    java.util.List<Empresa> empresas = empresaRepository.findAll();
                    configEmpresa = empresas.isEmpty() ? new Empresa() : empresas.get(0);
                }

                // Obter configurações específicas da empresa
                ConfiguracaoEmpresa configuracao = null;
                if (configEmpresa.getId() != null) {
                    configuracao = configuracaoEmpresaService.obterConfiguracao(configEmpresa.getId());
                }

                if (configEmpresa.getId() == null || configEmpresa.getNome() == null
                        || configEmpresa.getNome().isEmpty()) {
                    configEmpresa.setNome("MINHA EMPRESA (Configurar nas definições)");
                    configEmpresa.setNif("999999999");
                    configEmpresa.setEndereco("Endereço não configurado");
                    configEmpresa.setEmail("configurar@empresa.com");
                }

                // --- PALETA DE CORES PREMIUM ---
                java.awt.Color primaryColor = new java.awt.Color(0, 86, 179); // Corporate Blue
                java.awt.Color textColor = new java.awt.Color(44, 62, 80); // Anthracite Gray
                java.awt.Color lightGrayBg = new java.awt.Color(248, 249, 250);
                java.awt.Color zebraColor = new java.awt.Color(251, 251, 252);
                java.awt.Color borderColor = new java.awt.Color(233, 236, 239);

                // Fonts
                Font fontFactura = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 20, primaryColor);
                Font fontSubtitle = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 11, textColor);
                Font normal = FontFactory.getFont(FontFactory.HELVETICA, 9, textColor);
                Font bold = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 9, textColor);
                Font tableHeaderFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 9, java.awt.Color.WHITE);
                Font smallFont = FontFactory.getFont(FontFactory.HELVETICA, 7, new java.awt.Color(108, 117, 125));

                DecimalFormat df = new DecimalFormat("#,##0.00");

                // Barra de topo (Design Element)
                PdfPTable topBar = new PdfPTable(1);
                topBar.setWidthPercentage(100);
                PdfPCell barCell = new PdfPCell();
                barCell.setFixedHeight(4f);
                barCell.setBackgroundColor(primaryColor);
                barCell.setBorder(0);
                topBar.addCell(barCell);
                doc.add(topBar);
                doc.add(new Paragraph(" "));

                // Header Section
                PdfPTable mainHeader = new PdfPTable(2);
                mainHeader.setWidthPercentage(100);
                mainHeader.setWidths(new float[] { 7, 3 });

                String tituloDocumento;
                switch (fatura.getTipoDocumento() != null ? fatura.getTipoDocumento() : "FT") {
                    case "FP": tituloDocumento = pdfTranslation.t("pdf.fatura.tipo.fp", locale); break;
                    case "FR": tituloDocumento = pdfTranslation.t("pdf.fatura.tipo.fr", locale); break;
                    case "NC": tituloDocumento = pdfTranslation.t("pdf.fatura.tipo.nc", locale); break;
                    case "ND": tituloDocumento = pdfTranslation.t("pdf.fatura.tipo.nd", locale); break;
                    case "RC": tituloDocumento = "RECIBO DE QUITAÇÃO"; break;
                    case "AF": tituloDocumento = "FACTURA DE AUTO-FACTURAÇÃO"; break;
                    default:   tituloDocumento = pdfTranslation.t("pdf.fatura.tipo.ft", locale); break;
                }

                if ("ANULADA".equalsIgnoreCase(fatura.getStatus()) || "CANCELADA".equalsIgnoreCase(fatura.getStatus())
                        || "A".equalsIgnoreCase(fatura.getInvoiceStatus())) {
                    tituloDocumento += " " + pdfTranslation.t("pdf.fatura.anulada", locale);
                }

                PdfPCell titleCell = new PdfPCell();
                titleCell.setBorder(0);
                titleCell.addElement(new Phrase(tituloDocumento, fontFactura));
                Paragraph pNum = new Paragraph(fatura.getNumeroFatura(), fontSubtitle);
                titleCell.addElement(pNum);
                mainHeader.addCell(titleCell);

                PdfPCell logoCell = new PdfPCell();
                try {
                    String logoPath = configEmpresa.getLogotipo();
                    if (logoPath != null && !logoPath.isEmpty()) {
                        String caminhoAbsoluto = resolverCaminhoImagem(logoPath);
                        if (caminhoAbsoluto != null && !caminhoAbsoluto.isEmpty()) {
                            Image logo = Image.getInstance(caminhoAbsoluto);
                            logo.scaleToFit(120, 60);
                            logoCell = new PdfPCell(logo);
                        } else {
                            logoCell = new PdfPCell(new Phrase(configEmpresa.getNome(), fontSubtitle));
                        }
                    } else {
                        logoCell = new PdfPCell(new Phrase(configEmpresa.getNome(), fontSubtitle));
                    }
                } catch (Exception e) {
                    logoCell = new PdfPCell(new Phrase(configEmpresa.getNome(), fontSubtitle));
                }
                logoCell.setBorder(0);
                logoCell.setHorizontalAlignment(Element.ALIGN_RIGHT);
                mainHeader.addCell(logoCell);
                doc.add(mainHeader);

                doc.add(new Paragraph(" "));

                // Linha Separadora
                PdfPTable lineTable = new PdfPTable(1);
                lineTable.setWidthPercentage(100);
                PdfPCell lineCell = new PdfPCell();
                lineCell.setBorder(0);
                lineCell.setBorderWidthBottom(1f);
                lineCell.setBorderColorBottom(borderColor);
                lineTable.addCell(lineCell);
                doc.add(lineTable);

                doc.add(new Paragraph(" "));

                // Client & Meta Section
                PdfPTable infoTable = new PdfPTable(2);
                infoTable.setWidthPercentage(100);
                infoTable.setWidths(new float[] { 5, 5 });

                // Left: My Company Info
                PdfPCell myInfoCell = new PdfPCell();
                myInfoCell.setBorder(0);
                myInfoCell.setPaddingRight(20);
                myInfoCell.addElement(new Paragraph(pdfTranslation.t("pdf.fatura.de", locale), smallFont));
                myInfoCell.addElement(new Paragraph(configEmpresa.getNome(), bold));
                myInfoCell.addElement(new Paragraph(
                        configEmpresa.getEndereco() != null ? configEmpresa.getEndereco() : "Angola", normal));
                myInfoCell.addElement(new Paragraph(
                        "NIF: " + (configEmpresa.getNif() != null ? configEmpresa.getNif() : "999999999"), normal));
                if (configEmpresa.getTelefone() != null && !configEmpresa.getTelefone().isEmpty()) {
                    myInfoCell.addElement(new Paragraph("Tel: " + configEmpresa.getTelefone(), normal));
                }
                infoTable.addCell(myInfoCell);

                // Right: Bill To
                Compra c = fatura.getCompra();
                if (c != null && c.getId() != null) {
                    c = compraRepository.findById(c.getId()).orElse(c);
                }
                String nomeCli = c != null && c.getNomeCliente() != null ? c.getNomeCliente() : pdfTranslation.t("pdf.fatura.consumidor_final", locale);
                String nifCli = c != null && c.getNifCliente() != null ? c.getNifCliente() : "999999999";
                String endCli = c != null && c.getMoradaCliente() != null ? c.getMoradaCliente() : "";

                PdfPCell billToCell = new PdfPCell();
                billToCell.setBorder(0);
                billToCell.addElement(new Paragraph(pdfTranslation.t("pdf.fatura.facturado_a", locale), smallFont));
                billToCell.addElement(new Paragraph(nomeCli, bold));
                billToCell.addElement(new Paragraph("NIF: " + nifCli, normal));
                if (!endCli.isEmpty())
                    billToCell.addElement(new Paragraph(endCli, normal));
                infoTable.addCell(billToCell);

                doc.add(infoTable);
                doc.add(new Paragraph(" "));

                // Metadata Table (Horizontal bar style)
                PdfPTable metaBar = new PdfPTable(5);
                metaBar.setWidthPercentage(100);
                metaBar.setSpacingBefore(10);
                metaBar.setSpacingAfter(10);

                addMetaCell(metaBar, pdfTranslation.t("pdf.fatura.data_emissao", locale),
                        fatura.getDataEmissao() != null
                                ? new SimpleDateFormat("dd/MM/yyyy").format(fatura.getDataEmissao())
                                : "-",
                        smallFont, bold, lightGrayBg);
                addMetaCell(metaBar, pdfTranslation.t("pdf.fatura.data_vencimento", locale),
                        fatura.getDataEmissao() != null
                                ? new SimpleDateFormat("dd/MM/yyyy").format(fatura.getDataEmissao())
                                : "-",
                        smallFont, bold, lightGrayBg);
                addMetaCell(metaBar, pdfTranslation.t("pdf.fatura.moeda", locale), "AOA (Kwanza)", smallFont, bold, lightGrayBg);

                String refDoc = "N/A";
                if (fatura.getCompra() != null && fatura.getCompra().getFaturaReferencia() != null) {
                    java.util.List<Fatura> faturasOrig = faturaRepository
                            .findByCompra(fatura.getCompra().getFaturaReferencia());
                    refDoc = !faturasOrig.isEmpty() ? faturasOrig.get(0).getNumeroFatura()
                            : "#" + fatura.getCompra().getFaturaReferencia().getId();
                }
                addMetaCell(metaBar, pdfTranslation.t("pdf.fatura.doc_referencia", locale), refDoc, smallFont, bold, lightGrayBg);

                String estadoDoc = fatura.getStatus() != null ? fatura.getStatus().toUpperCase() : "NORMAL";
                if (fatura.getStatus() != null) {
                    switch (fatura.getStatus().toUpperCase()) {
                        case "VALIDADA":          estadoDoc = pdfTranslation.t("pdf.fatura.estado.validada", locale); break;
                        case "ANULADA":
                        case "CANCELADA":         estadoDoc = pdfTranslation.t("pdf.fatura.estado.anulada", locale); break;
                        case "PAGA":              estadoDoc = pdfTranslation.t("pdf.fatura.estado.paga", locale); break;
                        case "PARCIALMENTE_PAGA": estadoDoc = pdfTranslation.t("pdf.fatura.estado.paga_parcial", locale); break;
                        case "EMITIDA_OFFLINE":   estadoDoc = pdfTranslation.t("pdf.fatura.estado.offline", locale); break;
                        case "FALHA_ENVIO":        estadoDoc = pdfTranslation.t("pdf.fatura.estado.falha_envio", locale); break;
                        default:                  estadoDoc = fatura.getStatus().toUpperCase(); break;
                    }
                }
                addMetaCell(metaBar, pdfTranslation.t("pdf.fatura.estado", locale), estadoDoc, smallFont, bold, lightGrayBg);

                doc.add(metaBar);
                doc.add(new Paragraph(" "));

                // Items Table
                PdfPTable table = new PdfPTable(6);
                table.setWidthPercentage(100);
                table.setWidths(new float[] { 4f, 1f, 1.5f, 1f, 1.2f, 1.8f });

                addModernHeader(table, pdfTranslation.t("pdf.fatura.col.descricao", locale), tableHeaderFont, primaryColor);
                addModernHeader(table, pdfTranslation.t("pdf.fatura.col.qtd", locale), tableHeaderFont, primaryColor);
                addModernHeader(table, pdfTranslation.t("pdf.fatura.col.unitario", locale), tableHeaderFont, primaryColor);
                addModernHeader(table, pdfTranslation.t("pdf.fatura.col.iva", locale), tableHeaderFont, primaryColor);
                addModernHeader(table, pdfTranslation.t("pdf.fatura.col.val_iva", locale), tableHeaderFont, primaryColor);
                addModernHeader(table, pdfTranslation.t("pdf.fatura.col.total", locale), tableHeaderFont, primaryColor);

                double totalIva = 0;
                double subtotalGeral = 0;
                int rowCount = 0;

                if ("NC".equals(fatura.getTipoDocumento()) || "ND".equals(fatura.getTipoDocumento())) {
                    Devolucao dev = devolucaoRepository.findByNotaCredito(fatura);
                    if (dev != null && dev.getItens() != null) {
                        for (ItemDevolucao item : dev.getItens()) {
                            java.awt.Color currentBg = (rowCount % 2 == 0) ? java.awt.Color.WHITE : zebraColor;
                            double subtotal = item.getSubtotal() != null ? item.getSubtotal() : 0.0;
                            double valorIvaItem = item.getIvaValor() != null ? item.getIvaValor() : 0.0;
                            double percIva = item.getIvaPercentual() != null ? item.getIvaPercentual() : 0.0;

                            subtotalGeral += subtotal;
                            totalIva += valorIvaItem;

                            double precoItem = item.getPreco() != null ? item.getPreco() : 0.0;
                            double qtdItem = item.getQuantidade() != null ? item.getQuantidade() : 0.0;
                            String nomeProd = item.getProduto() != null ? item.getProduto().getNome() : "Produto N/A";
                            table.addCell(modernCell(nomeProd, normal, Element.ALIGN_LEFT, currentBg, borderColor));
                            table.addCell(modernCell(String.valueOf(qtdItem), normal, Element.ALIGN_CENTER,
                                    currentBg, borderColor));
                            table.addCell(modernCell(df.format(precoItem), normal, Element.ALIGN_RIGHT, currentBg,
                                    borderColor));
                            table.addCell(modernCell(df.format(percIva) + "%", normal, Element.ALIGN_CENTER, currentBg,
                                    borderColor));
                            table.addCell(modernCell(df.format(valorIvaItem), normal, Element.ALIGN_RIGHT, currentBg,
                                    borderColor));
                            table.addCell(
                                    modernCell(df.format(subtotal), bold, Element.ALIGN_RIGHT, currentBg, borderColor));
                            rowCount++;
                        }
                    }
                } else if (fatura.getCompra() != null && fatura.getCompra().getItens() != null) {
                    for (ao.co.hzconsultoria.efacturacao.model.ItemCompra item : fatura.getCompra().getItens()) {
                        java.awt.Color currentBg = (rowCount % 2 == 0) ? java.awt.Color.WHITE : zebraColor;
                        double subtotal = item.getSubtotal() != null ? item.getSubtotal() : 0.0;
                        double valorIvaItem = item.getIva() != null ? item.getIva() : 0.0;
                        double percIva = item.getIvaPercentual() != null ? item.getIvaPercentual() : 14.0;

                        subtotalGeral += subtotal;
                        totalIva += valorIvaItem;

                        double precoItem = item.getPreco() != null ? item.getPreco() : 0.0;
                        int qtdItem = item.getQuantidade() != null ? item.getQuantidade() : 0;
                        String nomeProd = item.getNomeProduto() != null ? item.getNomeProduto() : "Artigo";
                        table.addCell(
                                modernCell(nomeProd, normal, Element.ALIGN_LEFT, currentBg, borderColor));
                        table.addCell(modernCell(String.valueOf(qtdItem), normal, Element.ALIGN_CENTER,
                                currentBg, borderColor));
                        table.addCell(modernCell(df.format(precoItem), normal, Element.ALIGN_RIGHT, currentBg,
                                borderColor));
                        table.addCell(modernCell(df.format(percIva) + "%", normal, Element.ALIGN_CENTER, currentBg,
                                borderColor));
                        table.addCell(modernCell(df.format(valorIvaItem), normal, Element.ALIGN_RIGHT, currentBg,
                                borderColor));
                        table.addCell(
                                modernCell(df.format(subtotal), bold, Element.ALIGN_RIGHT, currentBg, borderColor));
                        rowCount++;
                    }
                }
                doc.add(table);

                // Totals Block
                PdfPTable totalTable = new PdfPTable(2);
                totalTable.setWidthPercentage(40);
                totalTable.setHorizontalAlignment(Element.ALIGN_RIGHT);
                totalTable.setSpacingBefore(20);

                double comissao = 0.0;
                if (fatura.getCompra() != null && fatura.getCompra().getComissaoMulticaixa() != null) {
                    comissao = fatura.getCompra().getComissaoMulticaixa();
                }
                double desconto = 0.0;
                if (fatura.getDesconto() != null && fatura.getDesconto() > 0) {
                    desconto = fatura.getDesconto();
                } else if (fatura.getCompra() != null && fatura.getCompra().getDesconto() != null) {
                    desconto = fatura.getCompra().getDesconto();
                }
                double totalFinalComLiquido = Math.max(0.0, (subtotalGeral - desconto) + totalIva) - comissao;

                addModernTotalRow(totalTable, pdfTranslation.t("pdf.fatura.subtotal", locale), df.format(subtotalGeral), normal, normal, null, borderColor);
                if (desconto > 0) {
                    Double descPerc = fatura.getDescontoPercentual() != null ? fatura.getDescontoPercentual()
                            : (fatura.getCompra() != null ? fatura.getCompra().getDescontoPercentual() : null);
                    String descLabel = "Desconto Comercial";
                    if (descPerc != null && descPerc > 0) {
                        descLabel += " (" + df.format(descPerc) + "%)";
                    }
                    addModernTotalRow(totalTable, descLabel, "-" + df.format(desconto) + " Kz", normal, normal, null, borderColor);
                }
                addModernTotalRow(totalTable, pdfTranslation.t("pdf.fatura.total_iva", locale), df.format(totalIva), normal, normal, null, borderColor);
                if (comissao > 0) {
                    addModernTotalRow(totalTable, pdfTranslation.t("pdf.fatura.desc_comissao", locale), "-" + df.format(comissao), normal, normal, null,
                            borderColor);
                }
                addModernTotalRow(totalTable, pdfTranslation.t("pdf.fatura.total_final", locale), df.format(totalFinalComLiquido) + " Kz", fontSubtitle,
                        fontSubtitle, lightGrayBg, primaryColor);

                doc.add(totalTable);

                // Footer Section
                doc.add(new Paragraph(" "));

                PdfPTable separator = new PdfPTable(1);
                separator.setWidthPercentage(100);
                PdfPCell sepCell = new PdfPCell();
                sepCell.setBorder(0);
                sepCell.setBorderWidthTop(0.5f);
                sepCell.setBorderColorTop(borderColor);
                separator.addCell(sepCell);
                doc.add(separator);

                doc.add(new Paragraph(" "));

                PdfPTable footerTable = new PdfPTable(2);
                footerTable.setWidthPercentage(100);
                footerTable.setWidths(new float[] { 6, 4 });

                PdfPCell qrCell = new PdfPCell();
                qrCell.setBorder(0);
                try {
                    String nifEmp = configEmpresa != null && configEmpresa.getNif() != null ? configEmpresa.getNif() : "999999999";
                    Image qr = ao.co.hzconsultoria.efacturacao.util.AgtQrCodeUtil.gerarQrCodeAgtPdfImage(nifEmp, fatura.getNumeroFatura());
                    if (qr != null) {
                        qr.scaleToFit(60, 60);
                        qrCell.addElement(qr);
                    }
                } catch (Exception ignored) {
                }

                String hash = fatura.getHash();
                String complianceHash = (hash != null && hash.length() >= 31)
                        ? "" + hash.charAt(0) + hash.charAt(10) + hash.charAt(20) + hash.charAt(30)
                        : "-";
                ConfiguracaoSistemaEntity configSistema = configuracaoSistemaRepository.findById(1L)
                        .orElse(new ConfiguracaoSistemaEntity());
                String certNo = (configSistema != null && configSistema.getAgtCertificadoNumero() != null)
                        ? configSistema.getAgtCertificadoNumero()
                        : "0000";

                String nomeOperador = null;
                if (fatura.getCompra() != null && fatura.getCompra().getUsuario() != null) {
                    nomeOperador = fatura.getCompra().getUsuario().getNome();
                    if (nomeOperador == null || nomeOperador.trim().isEmpty()) {
                        nomeOperador = fatura.getCompra().getUsuario().getLogin();
                    }
                }
                if (nomeOperador == null) {
                    Devolucao dev = devolucaoRepository.findByNotaCredito(fatura);
                    if (dev != null && dev.getUsuario() != null) {
                        nomeOperador = dev.getUsuario().getNome();
                        if (nomeOperador == null || nomeOperador.trim().isEmpty()) {
                            nomeOperador = dev.getUsuario().getLogin();
                        }
                    }
                }
                if (nomeOperador == null) {
                    ao.co.hzconsultoria.efacturacao.security.CustomUserDetails currentUser = ao.co.hzconsultoria.efacturacao.security.SecurityUtils
                            .getCurrentUser();
                    if (currentUser != null) {
                        nomeOperador = currentUser.getNome();
                        if (nomeOperador == null || nomeOperador.trim().isEmpty()) {
                            nomeOperador = currentUser.getUsername();
                        }
                    }
                }
                if (nomeOperador == null) {
                    nomeOperador = "N/A";
                }

                qrCell.addElement(new Paragraph(pdfTranslation.t("pdf.fatura.hash_agt", locale) + " " + hash, smallFont));
                qrCell.addElement(new Paragraph(pdfTranslation.t("pdf.fatura.operador", locale) + " " + nomeOperador, smallFont));
                qrCell.addElement(new Paragraph(
                        complianceHash + "-" + pdfTranslation.t("pdf.fatura.certificado", locale) + " " + certNo + "/AGT", smallFont));
                footerTable.addCell(qrCell);

                PdfPCell thanksCell = new PdfPCell();
                thanksCell.setBorder(0);
                thanksCell.setHorizontalAlignment(Element.ALIGN_RIGHT);
                Paragraph pThanks = new Paragraph(pdfTranslation.t("pdf.fatura.obrigado", locale), bold);
                pThanks.setAlignment(Element.ALIGN_RIGHT);
                thanksCell.addElement(pThanks);

                if (configuracao != null && configuracao.isUsarRodapePersonalizadoEmDocumentos()
                        && configuracao.getRodapePersonalizado() != null
                        && !configuracao.getRodapePersonalizado().isEmpty()) {
                    Paragraph pRodape = new Paragraph(configuracao.getRodapePersonalizado(), smallFont);
                    pRodape.setAlignment(Element.ALIGN_RIGHT);
                    thanksCell.addElement(pRodape);
                } else {
                    Paragraph p2 = new Paragraph(pdfTranslation.t("pdf.fatura.bens_servicos", locale), smallFont);
                    p2.setAlignment(Element.ALIGN_RIGHT);
                    thanksCell.addElement(p2);
                }
                footerTable.addCell(thanksCell);
                doc.add(footerTable);

                if ("FP".equals(fatura.getTipoDocumento())) {
                    Paragraph pWarning = new Paragraph(pdfTranslation.t("pdf.fatura.nao_serve_factura", locale), bold);
                    pWarning.setAlignment(Element.ALIGN_CENTER);
                    pWarning.setSpacingBefore(15);
                    doc.add(pWarning);
                }

            } finally {
                if (doc.isOpen()) {
                    doc.close();
                }
            }

            // After document and stream are closed, move temp to final atomically
            try {
                Files.move(tempPath, finalPath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                log.info("Movido PDF temporário {} para {}", tempPath, finalPath);
            } catch (java.nio.file.AtomicMoveNotSupportedException amnse) {
                // Fallback if atomic move is not supported on the filesystem
                Files.move(tempPath, finalPath, StandardCopyOption.REPLACE_EXISTING);
                log.info("Movido (fallback) PDF temporário {} para {}", tempPath, finalPath);
            }
        }
    }

    /**
     * Resolve o caminho absoluto de uma imagem armazenada em /uploads/
     * Converte uma URL relativa como "/uploads/logo/..." em um caminho absoluto
     * acessível
     */
    private String resolverCaminhoImagem(String caminhoRelativo) {
        if (caminhoRelativo == null || caminhoRelativo.isEmpty()) {
            return null;
        }

        // Se já é um caminho absoluto, retorna como está
        if (new File(caminhoRelativo).isAbsolute()) {
            return caminhoRelativo;
        }

        // Remove a barra inicial se existir (/uploads/logo/... -> uploads/logo/...)
        String caminhoLimpo = caminhoRelativo.startsWith("/") ? caminhoRelativo.substring(1) : caminhoRelativo;

        // Resolve a partir do diretório raiz do projeto
        Path projectRoot = Paths.get("").toAbsolutePath().normalize();

        // Constrói o caminho absoluto completo
        Path imagemPath = projectRoot.resolve(caminhoLimpo).normalize();

        // Verifica se o arquivo existe antes de retornar
        if (Files.exists(imagemPath)) {
            return imagemPath.toString();
        }

        log.warn("Arquivo de imagem não encontrado: {}", imagemPath);
        return null;
    }

    private void addMetaCell(PdfPTable table, String label, String value, Font labelFont, Font valueFont,
            java.awt.Color bg) {
        PdfPCell cell = new PdfPCell();
        cell.setBackgroundColor(bg);
        cell.setBorder(0);
        cell.setPadding(8);
        cell.addElement(new Paragraph(label, labelFont));
        cell.addElement(new Paragraph(value, valueFont));
        table.addCell(cell);
    }

    private void addModernTotalRow(PdfPTable table, String label, String value, Font labelFont, Font valueFont,
            java.awt.Color bg, java.awt.Color borderColor) {
        PdfPCell c1 = new PdfPCell(new Phrase(label, labelFont));
        c1.setBorder(0);
        c1.setBorderWidthBottom(0.5f);
        c1.setBorderColorBottom(borderColor);
        c1.setPadding(6);
        if (bg != null)
            c1.setBackgroundColor(bg);
        table.addCell(c1);

        PdfPCell c2 = new PdfPCell(new Phrase(value, valueFont));
        c2.setBorder(0);
        c2.setBorderWidthBottom(0.5f);
        c2.setBorderColorBottom(borderColor);
        c2.setPadding(6);
        c2.setHorizontalAlignment(Element.ALIGN_RIGHT);
        if (bg != null)
            c2.setBackgroundColor(bg);
        table.addCell(c2);
    }

    private PdfPCell modernCell(String text, Font font, int align, java.awt.Color bg, java.awt.Color borderColor) {
        PdfPCell c = new PdfPCell(new Phrase(text, font));
        c.setBorder(0);
        c.setBorderWidthBottom(0.5f);
        c.setBorderColorBottom(borderColor);
        c.setPadding(8);
        c.setBackgroundColor(bg);
        c.setHorizontalAlignment(align);
        return c;
    }

    private void addModernHeader(PdfPTable table, String text, Font font, java.awt.Color bg) {
        PdfPCell c = new PdfPCell(new Phrase(text, font));
        c.setBackgroundColor(bg);
        c.setBorder(0);
        c.setPadding(10);
        c.setHorizontalAlignment(Element.ALIGN_LEFT);
        table.addCell(c);
    }

    private Image gerarQrCode(String nifEmissor, String numeroDocumento) {
        return ao.co.hzconsultoria.efacturacao.util.AgtQrCodeUtil.gerarQrCodeAgtPdfImage(nifEmissor, numeroDocumento);
    }

    public void gerarFatura(Carrinho carrinho) {
        // Lógica para gerar fatura a partir do carrinho
        // (implementar conforme necessidade do negócio)
    }

    public String gerarFatura(Compra compra) {
        StringBuilder fatura = new StringBuilder();
        fatura.append("Fatura\n");
        fatura.append("Data: ").append(compra.getDataCompra()).append("\n");
        fatura.append("Itens:\n");

        compra.getItens().forEach(item -> {
            fatura.append(item.getNomeProduto())
                    .append(" - Qtd: ").append(item.getQuantidade())
                    .append(" - Preço: ").append(item.getPreco())
                    .append(" - Subtotal: ").append(item.getSubtotal())
                    .append("\n");
        });

        fatura.append("Total: ").append(compra.getTotal()).append("\n");
        return fatura.toString();
    }

    // ─── NOVAS OPERAÇÕES PARA FACTURAS FT ───

    /**
     * Verifica se uma factura pode ser modificada (não foi validada pela AGT)
     */
    public void verificarMutabilidade(Fatura fatura) throws IllegalStateException {
        if (fatura.getValidadaAgt() != null && fatura.getValidadaAgt()) {
            throw new IllegalStateException(
                    "Factura " + fatura.getNumeroFatura()
                            + " foi validada pela AGT e não pode ser alterada ou eliminada.");
        }
    }

    /**
     * Imprime uma factura e regista o evento
     */
    public void imprimirFatura(Long id) throws Exception {
        Fatura fatura = faturaRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Factura não encontrada"));

        verificarMutabilidade(fatura);

        fatura.setImpresso(true);
        fatura.setDataImpressao(new Date());
        faturaRepository.save(fatura);

        log.info("Factura {} marcada como impressa em {}", fatura.getNumeroFatura(), fatura.getDataImpressao());
    }

    /**
     * Envia uma factura por email com o PDF em anexo
     */
    public void enviarPorEmail(Long id, String emailDestino) throws Exception {
        Fatura fatura = faturaRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Factura não encontrada"));

        if (emailDestino == null || emailDestino.trim().isEmpty()) {
            throw new IllegalArgumentException("Email de destino não fornecido");
        }

        // Gerar PDF se não existir
        String filePath = "./uploads/faturas/" + fatura.getNumeroFatura() + ".pdf";
        File pdfFile = new File(filePath);

        if (!pdfFile.exists()) {
            gerarPdfFatura(fatura, LocaleContextHolder.getLocale());
        }

        // Preparar conteúdo do email
        String assunto = "Factura " + fatura.getNumeroFatura();
        String corpo = gerarCorpoEmailFactura(fatura);

        // Enviar email com anexo
        try {
            dynamicMailService.enviarEmailComAnexo(
                    fatura.getEmpresa() != null ? fatura.getEmpresa().getId() : null,
                    emailDestino,
                    assunto,
                    corpo,
                    fatura.getNumeroFatura() + ".pdf",
                    pdfFile);

            fatura.setEmailEnviado(true);
            fatura.setDataEmail(new Date());
            faturaRepository.save(fatura);

            log.info("Factura {} enviada por email para {}", fatura.getNumeroFatura(), emailDestino);
        } catch (Exception e) {
            log.error("Erro ao enviar factura por email: {}", e.getMessage());
            throw e;
        }
    }

    /**
     * Registar pagamento total de uma factura
     */
    public Fatura registarPagamentoTotal(Long id, String metodo, String referencia) throws Exception {
        Fatura fatura = faturaRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Factura não encontrada"));

        verificarMutabilidade(fatura);

        Double total = fatura.getTotal() != null ? fatura.getTotal() : 0.0;

        fatura.setValorPago(total);
        fatura.setValorEmAberto(0.0);
        fatura.setStatus("PAGA");

        Fatura faturaAtualizada = faturaRepository.save(fatura);

        // Atualizar status da compra associada
        if (faturaAtualizada.getCompra() != null) {
            faturaAtualizada.getCompra().setStatus("PAGA");
            faturaAtualizada.getCompra().setValorPago(total);
            faturaAtualizada.getCompra().setDataPagamento(java.time.LocalDateTime.now());
            compraRepository.save(faturaAtualizada.getCompra());
        }

        // Regenerar o PDF com o estado atualizado
        gerarPdfFatura(faturaAtualizada, LocaleContextHolder.getLocale());

        // Gerar Factura-Recibo
        try {
            emitirReciboPagamento(fatura.getCompra(), total);
        } catch (Exception e) {
            log.warn("Pagamento registado mas falha ao gerar recibo: {}", e.getMessage());
        }

        return faturaAtualizada;
    }

    /**
     * Registar pagamento parcial de uma factura
     */
    public Fatura registarPagamentoParcial(Long id, Double valor, String metodo, String referencia) throws Exception {
        Fatura fatura = faturaRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Factura não encontrada"));

        verificarMutabilidade(fatura);

        if (valor == null || valor <= 0) {
            throw new IllegalArgumentException("Valor de pagamento inválido");
        }

        Double total = fatura.getTotal() != null ? fatura.getTotal() : 0.0;
        Double valorAtionalmentePago = fatura.getValorPago() != null ? fatura.getValorPago() : 0.0;
        Double novoValorPago = valorAtionalmentePago + valor;

        if (novoValorPago > total) {
            throw new IllegalArgumentException("Valor de pagamento excede o total da factura");
        }

        fatura.setValorPago(novoValorPago);
        fatura.setValorEmAberto(total - novoValorPago);

        if (novoValorPago.equals(total)) {
            fatura.setStatus("PAGA");
        } else {
            fatura.setStatus("PARCIALMENTE_PAGA");
        }

        Fatura faturaAtualizada = faturaRepository.save(fatura);

        // Atualizar status da compra associada
        if (faturaAtualizada.getCompra() != null) {
            faturaAtualizada.getCompra().setStatus(faturaAtualizada.getStatus());
            faturaAtualizada.getCompra().setValorPago(novoValorPago);
            compraRepository.save(faturaAtualizada.getCompra());
        }

        // Regenerar o PDF com o estado atualizado
        gerarPdfFatura(faturaAtualizada);

        // Gerar Factura-Recibo para o pagamento parcial
        try {
            emitirReciboPagamento(fatura.getCompra(), valor);
        } catch (Exception e) {
            log.warn("Pagamento parcial registado mas falha ao gerar recibo: {}", e.getMessage());
        }

        return faturaAtualizada;
    }

    /**
     * Converter uma Factura (FT) em Factura-Recibo (FR) após pagamento.
     * Marca a FT original e a Compra associada como PAGA.
     */
    public Fatura converterParaFaturaRecibo(Long faturaId) throws Exception {
        Fatura fatura = faturaRepository.findById(faturaId)
                .orElseThrow(() -> new RuntimeException("Factura não encontrada com ID: " + faturaId));

        if (!"FT".equals(fatura.getTipoDocumento())) {
            throw new IllegalArgumentException("Apenas facturas do tipo FT podem ser convertidas para Factura-Recibo");
        }

        Compra compra = fatura.getCompra();
        if (compra == null) {
            throw new IllegalStateException("Compra associada à factura não encontrada");
        }

        Double total = fatura.getTotal() != null ? fatura.getTotal() : 0.0;

        // 1. Marcar a Fatura FT original como PAGA
        fatura.setStatus("PAGA");
        fatura.setValorPago(total);
        fatura.setValorEmAberto(0.0);
        faturaRepository.save(fatura);

        // 2. Marcar a Compra original como PAGA
        compra.setStatus("PAGA");
        compra.setValorPago(total);
        compra.setDataPagamento(java.time.LocalDateTime.now());
        compraRepository.save(compra);

        // Regenerar o PDF da fatura FT com o estado PAGA
        gerarPdfFatura(fatura, LocaleContextHolder.getLocale());

        // 3. Emitir a nova Fatura do tipo FR
        return emitirReciboPagamento(compra, total);
    }

    /**
     * Emitir Nota de Débito (ND) - Incremento de débito após emissão de FT
     */
    public Fatura emitirNotaDebito(Long faturaReferenciaId, Double valorAdicional, String motivo) throws Exception {
        Fatura faturaReferencia = faturaRepository.findById(faturaReferenciaId)
                .orElseThrow(() -> new RuntimeException("Factura de referência não encontrada"));

        if (!"FT".equals(faturaReferencia.getTipoDocumento())) {
            throw new IllegalArgumentException("Nota de Débito só pode ser emitida contra uma Factura (FT)");
        }

        Devolucao devolucaoFicticia = new Devolucao();
        devolucaoFicticia.setEmpresa(faturaReferencia.getEmpresa());
        devolucaoFicticia.setTotal(valorAdicional);
        devolucaoFicticia.setIva(0.0); // Será definido no método
        devolucaoFicticia.setMotivo(motivo != null ? motivo : "Nota de Débito");

        Fatura nota = emitirNota(devolucaoFicticia, "ND");
        nota.setFaturaReferencia(faturaReferencia);

        return faturaRepository.save(nota);
    }

    /**
     * Consultar estado AGT de uma factura
     */
    public Map<String, Object> consultarEstadoAgt(Long id) throws Exception {
        Fatura fatura = faturaRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Factura não encontrada"));

        Map<String, Object> resultado = new java.util.HashMap<>();
        resultado.put("numeroFatura", fatura.getNumeroFatura());
        resultado.put("tipoDocumento", fatura.getTipoDocumento());
        resultado.put("dataEmissao", fatura.getDataEmissao());
        resultado.put("enviadaAgt", fatura.isEnviadaAGT());
        resultado.put("validadaAgt", fatura.getValidadaAgt());
        resultado.put("status", fatura.getStatus());
        resultado.put("codigoAgt", fatura.getCodigoAgt());
        resultado.put("hash", fatura.getHash());

        // Se ainda não foi validada, tentar validar
        if (!fatura.isEnviadaAGT()) {
            try {
                AgtResponse response = agtService.enviarFatura(fatura);
                resultado.put("mensagemAgt", response.getMensagem());
                resultado.put("sucessoAgt", response.isSucesso());
            } catch (Exception e) {
                resultado.put("mensagemAgt", "Erro ao validar na AGT: " + e.getMessage());
                resultado.put("sucessoAgt", false);
            }
        } else {
            resultado.put("mensagemAgt", "Factura já foi validada na AGT");
            resultado.put("sucessoAgt", true);
        }

        return resultado;
    }

    /**
     * Anular uma factura (marca como anulada)
     */
    public Fatura anularFatura(Long id, String motivo) throws Exception {
        Fatura fatura = faturaRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Factura não encontrada"));

        verificarMutabilidade(fatura);

        if (!"RASCUNHO".equals(fatura.getStatus()) && !"EMITIDA".equals(fatura.getStatus())) {
            throw new IllegalStateException(
                    "Apenas facturas em Rascunho ou Emitida podem ser anuladas");
        }

        fatura.setStatus("ANULADA");
        fatura.setInvoiceStatus("A"); // Status A = Anulada

        Fatura faturaAnulada = faturaRepository.save(fatura);

        // Atualizar status da compra associada
        if (faturaAnulada.getCompra() != null) {
            faturaAnulada.getCompra().setStatus("CANCELADA");
            faturaAnulada.getCompra().setMotivoAnulacao(motivo);
            compraRepository.save(faturaAnulada.getCompra());
        }

        // Regenerar o PDF com o estado atualizado
        gerarPdfFatura(faturaAnulada, LocaleContextHolder.getLocale());

        log.info("Factura {} anulada. Motivo: {}", fatura.getNumeroFatura(), motivo);

        return faturaAnulada;
    }

    // ─── MÉTODO AUXILIAR ───

    /**
     * Gera o corpo do email para uma factura
     */
    private String gerarCorpoEmailFactura(Fatura fatura) {
        StringBuilder html = new StringBuilder();
        html.append("<html><body style='font-family: Arial, sans-serif;'>\n");
        html.append("<h2>Factura ").append(fatura.getNumeroFatura()).append("</h2>\n");
        html.append("<p>Prezado Cliente,</p>\n");
        html.append("<p>Segue em anexo a factura referente à sua compra realizada em ")
                .append(new SimpleDateFormat("dd/MM/yyyy").format(fatura.getDataEmissao()))
                .append(".</p>\n");
        html.append("<table style='width: 100%; border-collapse: collapse;'>\n");
        html.append("<tr><td><strong>Número:</strong></td><td>").append(fatura.getNumeroFatura())
                .append("</td></tr>\n");
        html.append("<tr><td><strong>Data:</strong></td><td>")
                .append(new SimpleDateFormat("dd/MM/yyyy").format(fatura.getDataEmissao()))
                .append("</td></tr>\n");
        String estadoDoc = "Normal";
        if (fatura.getStatus() != null) {
            switch (fatura.getStatus().toUpperCase()) {
                case "VALIDADA":
                    estadoDoc = "Validada";
                    break;
                case "ANULADA":
                case "CANCELADA":
                    estadoDoc = "Anulada";
                    break;
                case "PAGA":
                    estadoDoc = "Paga";
                    break;
                case "PARCIALMENTE_PAGA":
                    estadoDoc = "Parcialmente Paga";
                    break;
                case "EMITIDA_OFFLINE":
                    estadoDoc = "Emitida Offline";
                    break;
                case "FALHA_ENVIO":
                    estadoDoc = "Falha no Envio";
                    break;
                default:
                    estadoDoc = fatura.getStatus();
                    break;
            }
        }
        html.append("<tr><td><strong>Estado:</strong></td><td>").append(estadoDoc).append("</td></tr>\n");
        html.append("<tr><td><strong>Total:</strong></td><td>")
                .append(String.format("%.2f", fatura.getTotal()))
                .append(" Kz</td></tr>\n");
        html.append("</table>\n");
        html.append("<p>Para qualquer dúvida, por favor contacte-nos.</p>\n");
        html.append("<p>Obrigado pela preferência!</p>\n");
        html.append("</body></html>\n");
        return html.toString();
    }
}
