package ao.co.hzconsultoria.efacturacao.controller;

import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Optional;
import ao.co.hzconsultoria.efacturacao.model.Cliente;
import org.springframework.transaction.annotation.Transactional;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import ao.co.hzconsultoria.efacturacao.model.Compra;
import ao.co.hzconsultoria.efacturacao.model.Fatura;
import ao.co.hzconsultoria.efacturacao.model.ItemCompra;
import ao.co.hzconsultoria.efacturacao.model.Produto;
import ao.co.hzconsultoria.efacturacao.repository.CategoriaRepository;
import ao.co.hzconsultoria.efacturacao.repository.ClienteRepository;
import ao.co.hzconsultoria.efacturacao.repository.CompraRepository;
import ao.co.hzconsultoria.efacturacao.repository.ProdutoRepository;
import ao.co.hzconsultoria.efacturacao.repository.FaturaRepository;
import ao.co.hzconsultoria.efacturacao.service.FaturaService;
import ao.co.hzconsultoria.efacturacao.service.GuiaRemessaService;
import ao.co.hzconsultoria.efacturacao.service.VendaService;
import ao.co.hzconsultoria.efacturacao.service.ProdutoService;
import ao.co.hzconsultoria.efacturacao.model.ConfiguracaoPos;
import ao.co.hzconsultoria.efacturacao.model.Empresa;
import ao.co.hzconsultoria.efacturacao.model.GuiaRemessa;
import ao.co.hzconsultoria.efacturacao.repository.EmpresaRepository;
import ao.co.hzconsultoria.efacturacao.service.PosService;
import ao.co.hzconsultoria.efacturacao.service.StockService;
import ao.co.hzconsultoria.efacturacao.security.SecurityUtils;


@Controller
public class CompraController {

    @Autowired
    private ProdutoRepository produtoRepository;

    @Autowired
    private CategoriaRepository categoriaRepository;

    @Autowired
    private VendaService vendaService;

    @Autowired
    private FaturaService faturaService;

    @Autowired
    private GuiaRemessaService guiaRemessaService;

    @Autowired
    private ClienteRepository clienteRepository;

    @Autowired
    private CompraRepository compraRepository;

    @Autowired
    private ProdutoService produtoService;

    @Autowired
    private FaturaRepository faturaRepository;

    @Autowired
    private ao.co.hzconsultoria.efacturacao.service.CaixaService caixaService;

    @Autowired
    private StockService stockService;

    @Autowired
    private PosService posService;

    @Autowired
    private EmpresaRepository empresaRepository;

    @Transactional(readOnly = true)
    @GetMapping("/pos")
    public String abrirPDV(Model model, org.springframework.web.servlet.mvc.support.RedirectAttributes ra) {
        if (!caixaService.isCaixaAberto()) {
            ra.addFlashAttribute("mensagem_erro", "Atenção: O caixa está fechado. Tem de fazer a abertura do caixa antes de realizar vendas.");
            return "redirect:/caixa/abertura";
        }

        Long empresaId = SecurityUtils.getCurrentEmpresaId();
        List<Produto> produtos;
        if (empresaId != null) {
            produtos = produtoRepository.findByEmpresa_Id(empresaId);
        } else {
            produtos = produtoRepository.findAll();
        }

        List<ao.co.hzconsultoria.efacturacao.model.Categoria> categorias;
        if (empresaId != null) {
            categorias = categoriaRepository.findByEmpresa_Id(empresaId);
        } else {
            categorias = categoriaRepository.findAll();
        }

        // Carregar configuração POS (inclui modo restauração)
        Empresa empresa = null;
        if (empresaId != null) {
            empresa = empresaRepository.findById(empresaId).orElse(null);
        }
        if (empresa == null) {
            empresa = empresaRepository.findAll().stream().findFirst().orElse(null);
        }
        ConfiguracaoPos configPos = posService.obterOuCriarConfiguracaoPos(empresa);
        boolean modoRestauracao = configPos.getModoRestauracaoAtivo();

        List<Cliente> rawClientes;
        if (empresaId != null) {
            rawClientes = clienteRepository.findByEmpresa_Id(empresaId);
        } else {
            rawClientes = clienteRepository.findAll();
        }

        // Deduplicar clientes e excluir Consumidor Final (já presente como opção inicial no select)
        Map<String, Cliente> clientesUnicos = new LinkedHashMap<>();
        if (rawClientes != null) {
            for (Cliente c : rawClientes) {
                if (c == null) continue;
                String nif = c.getNif() != null ? c.getNif().trim() : "";
                String nome = c.getNome() != null ? c.getNome().trim() : "";

                if ("999999999".equals(nif) || "Consumidor Final".equalsIgnoreCase(nome)) {
                    continue;
                }

                String chave = (!nif.isEmpty() && !"999999999".equals(nif))
                        ? "NIF:" + nif.toUpperCase()
                        : "NOME:" + nome.toUpperCase() + "|" + (c.getTelefone() != null ? c.getTelefone().trim() : "");

                clientesUnicos.putIfAbsent(chave, c);
            }
        }
        List<Cliente> clientes = new ArrayList<>(clientesUnicos.values());
        clientes.sort(Comparator.comparing(c -> c.getNome() != null ? c.getNome() : "", String.CASE_INSENSITIVE_ORDER));

        model.addAttribute("produtos", produtos);
        model.addAttribute("categorias", categorias);
        model.addAttribute("clientes", clientes);
        model.addAttribute("caixaAberto", caixaService.getCaixaAbertoAtual());
        model.addAttribute("modoRestauracao", modoRestauracao);
        java.util.Set<Long> bloqueados = stockService.listarProdutosEmInventarioParcial();
        model.addAttribute("produtosBloqueados", bloqueados);
        return "pos";
    }

    @PostMapping("/finalizar")
    public String finalizarVenda(@RequestParam("itens") String itensJson) {
        System.out.println(itensJson);
        return "redirect:/pos";
    }

    @ResponseBody
    @PostMapping("/api/compras/single")
    public ResponseEntity<?> finalizarCompraSingle(@RequestBody Compra compra) {
        if (compra == null || compra.getItens() == null || compra.getItens().isEmpty()) {
            return ResponseEntity.badRequest().body("Compra ou itens não podem ser nulos ou vazios");
        }
        java.util.Set<Long> bloqueados = stockService.listarProdutosEmInventarioParcial();
        for (ItemCompra it : compra.getItens()) {
            if (it.getProdutoId() != null && bloqueados.contains(it.getProdutoId())) {
                return ResponseEntity.badRequest().body("Produto em inventário parcial: venda bloqueada. ProdutoId=" + it.getProdutoId());
            }
        }
        compra.getItens().forEach(item -> item.setCompra(compra));
        resolverCliente(compra);
        String tipoDocumento = compra.getTipoDocumento();
        if (tipoDocumento == null || tipoDocumento.trim().isEmpty()) {
            tipoDocumento = "FT";
        }
        Compra compraSalva = vendaService.finalizarVenda(compra, tipoDocumento);

        java.util.List<Fatura> faturas = faturaRepository.findByCompra(compraSalva);
        String numeroDoc = !faturas.isEmpty() ? faturas.get(0).getNumeroFatura() : "DOC-" + compraSalva.getId();

        if (!faturas.isEmpty()) {
            try {
                faturaService.gerarPdfFatura(faturas.get(0));
            } catch (Exception e) {
                System.err.println("Aviso ao regenerar PDF: " + e.getMessage());
            }
        }

        String pdfViewUrl = "/api/compras/" + compraSalva.getId() + "/pdf";
        String pdfDownloadUrl = "/api/compras/" + compraSalva.getId() + "/pdf?download=true";
        java.util.Map<String, Object> response = new java.util.HashMap<>();
        response.put("pdfPath", pdfViewUrl);
        response.put("url", pdfViewUrl);
        response.put("downloadUrl", pdfDownloadUrl);
        if (!faturas.isEmpty()) {
            response.put("faturaId", faturas.get(0).getId());
            response.put("numeroFatura", numeroDoc);
        }
        response.put("compraId", compraSalva.getId());
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(response);
    }

    @ResponseBody
    @PostMapping("/api/compras/proforma")
    public ResponseEntity<?> emitirProforma(@RequestBody Compra compra) {
        if (compra == null || compra.getItens() == null || compra.getItens().isEmpty()) {
            return ResponseEntity.badRequest().body("Compra ou itens não podem ser nulos ou vazios");
        }
        java.util.Set<Long> bloqueados2 = stockService.listarProdutosEmInventarioParcial();
        for (ItemCompra it : compra.getItens()) {
            if (it.getProdutoId() != null && bloqueados2.contains(it.getProdutoId())) {
                return ResponseEntity.badRequest().body("Produto em inventário parcial: proforma bloqueada. ProdutoId=" + it.getProdutoId());
            }
        }

        // Suporte a edição: se a compra tem ID, actualiza a pró-forma existente
        Compra compraParaFinalizar = compra; // por defeito, processamos a compra recebida
        if (compra.getId() != null) {
            java.util.Optional<Compra> existingOpt = compraRepository.findById(compra.getId());
            if (existingOpt.isPresent()) {
                Compra existing = existingOpt.get();
                String st = existing.getStatus();
                if ("CONVERTIDA".equals(st) || "ANULADA".equals(st) || "CANCELADA".equals(st)) {
                    return ResponseEntity.badRequest().body("Não é possível editar uma pró-forma " + st.toLowerCase() + ".");
                }
                // Actualizar faturas e PDFs antigos (Sem eliminar registos fiscais)
                java.util.List<Fatura> oldFaturas = faturaRepository.findByCompra(existing);
                for (Fatura f : oldFaturas) {
                    java.io.File pdf = new java.io.File("./uploads/faturas/" + f.getNumeroFatura() + ".pdf");
                    if (!pdf.exists()) {
                        pdf = new java.io.File("src/main/resources/static/uploads/faturas/" + f.getNumeroFatura() + ".pdf");
                    }
                    if (!pdf.exists()) {
                        pdf = new java.io.File("target/classes/static/uploads/faturas/" + f.getNumeroFatura() + ".pdf");
                    }
                    if (pdf.exists()) { pdf.delete(); }
                }
                existing.getItens().clear();
                compraRepository.saveAndFlush(existing);
                // Actualizar dados do cliente com base na compra enviada
                resolverCliente(compra);
                existing.setCliente(compra.getCliente());
                existing.setNomeCliente(compra.getNomeCliente());
                existing.setNifCliente(compra.getNifCliente());
                existing.setMoradaCliente(compra.getMoradaCliente());
                existing.setTelefoneCliente(compra.getTelefoneCliente());
                existing.setEmailCliente(compra.getEmailCliente());
                existing.setFormaPagamento(compra.getFormaPagamento());
                existing.setStatus("EMITIDA");
                for (ItemCompra it : compra.getItens()) {
                    it.setCompra(existing);
                    existing.getItens().add(it);
                }
                // Não reatribuir a variável 'compra' (evita problemas com capturas em lambdas);
                // em vez disso processamos a entidade existente
                compraParaFinalizar = existing;
            }
        } else {
            compra.getItens().forEach(item -> item.setCompra(compra));
            resolverCliente(compra);
        }

        Compra compraSalva = vendaService.finalizarVenda(compraParaFinalizar, "FP");

        java.util.List<Fatura> faturas = faturaRepository.findByCompra(compraSalva);
        String numeroDoc = !faturas.isEmpty() ? faturas.get(0).getNumeroFatura() : "FP-" + compraSalva.getId();

        if (!faturas.isEmpty()) {
            try {
                faturaService.gerarPdfFatura(faturas.get(0));
            } catch (Exception e) {
                System.err.println("Aviso ao regenerar PDF proforma: " + e.getMessage());
            }
        }

        String pdfViewUrl = "/api/compras/" + compraSalva.getId() + "/pdf";
        String pdfDownloadUrl = "/api/compras/" + compraSalva.getId() + "/pdf?download=true";
        java.util.Map<String, Object> response = new java.util.HashMap<>();
        response.put("pdfPath", pdfViewUrl);
        response.put("url", pdfViewUrl);
        response.put("downloadUrl", pdfDownloadUrl);
        if (!faturas.isEmpty()) {
            response.put("faturaId", faturas.get(0).getId());
            response.put("numeroFatura", numeroDoc);
        }
        response.put("compraId", compraSalva.getId());
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(response);
    }

    @ResponseBody
    @PostMapping("/api/compras/guia")
    public ResponseEntity<?> emitirGuia(@RequestBody Compra compra) {
        if (compra == null || compra.getItens() == null || compra.getItens().isEmpty()) {
            return ResponseEntity.badRequest().body("Compra ou itens não podem ser nulos ou vazios");
        }
        java.util.Set<Long> bloqueados3 = stockService.listarProdutosEmInventarioParcial();
        for (ItemCompra it : compra.getItens()) {
            if (it.getProdutoId() != null && bloqueados3.contains(it.getProdutoId())) {
                return ResponseEntity.badRequest().body("Produto em inventário parcial: guia bloqueada. ProdutoId=" + it.getProdutoId());
            }
        }
        compra.getItens().forEach(item -> item.setCompra(compra));
        resolverCliente(compra);

        // 1. Finalizar a venda como uma FR/FT padrão para garantir stock e fatura base
        Compra compraSalva = vendaService.finalizarVenda(compra);
        faturaService.emitirFatura(compraSalva);

        // 2. Gerar a Guia de Remessa a partir da venda salva
        GuiaRemessa guia = guiaRemessaService.gerarGuiaAPartirDeFatura(compraSalva.getId());

        // 3. Preencher dados de transporte vindos do POS
        if (compra.getMotorista() != null) guia.setMotorista(compra.getMotorista());
        if (compra.getMatriculaViatura() != null) guia.setMatriculaViatura(compra.getMatriculaViatura());
        if (compra.getLocalCarga() != null) guia.setLocalCarga(compra.getLocalCarga());
        if (compra.getLocalDescarga() != null) guia.setLocalDescarga(compra.getLocalDescarga());

        // 4. Salvar para disparar geração de PDF e registo AGT
        guiaRemessaService.salvar(guia);

        String pdfFile = "/uploads/guias/" + guia.getNumeroGuia() + ".pdf";
        java.util.Map<String, String> response = new java.util.HashMap<>();
        response.put("pdfPath", pdfFile);
        response.put("url", pdfFile);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(response);
    }

    /**
     * Resolve os dados de identificação do cliente.
     * Se clienteId foi enviado, busca o Cliente na BD e popula os campos.
     * Caso contrário usa os dados diretos (novo cliente temporário) ou Consumidor Final.
     */
    private void resolverCliente(Compra compra) {
        if (compra.getCliente() != null && compra.getCliente().getId() != null) {
            clienteRepository.findById(compra.getCliente().getId()).ifPresent(c -> {
                compra.setCliente(c);
                compra.setNomeCliente(c.getNome());
                compra.setNifCliente(c.getNif() != null ? c.getNif() : "999999999");
                compra.setMoradaCliente(c.getEndereco());
                compra.setTelefoneCliente(c.getTelefone());
                compra.setEmailCliente(c.getEmail());
            });
        } else {
            if (compra.getNomeCliente() == null || compra.getNomeCliente().trim().isEmpty() || "Consumidor Final".equalsIgnoreCase(compra.getNomeCliente())) {
                compra.setNomeCliente("Consumidor Final");
                compra.setNifCliente("999999999");
                compra.setCliente(null);
            } else {
                String nif = compra.getNifCliente() != null ? compra.getNifCliente().trim() : "999999999";
                Long empresaId = SecurityUtils.getCurrentEmpresaId();
                if (!"999999999".equals(nif) && empresaId != null) {
                    Optional<Cliente> existente = clienteRepository.findByNifAndEmpresa_Id(nif, empresaId);
                    if (existente.isPresent()) {
                        Cliente c = existente.get();
                        compra.setCliente(c);
                        compra.setNomeCliente(c.getNome());
                        compra.setNifCliente(c.getNif());
                        return;
                    }
                }

                ao.co.hzconsultoria.efacturacao.model.Cliente novoCliente = new ao.co.hzconsultoria.efacturacao.model.Cliente();
                novoCliente.setNome(compra.getNomeCliente());
                novoCliente.setNif(nif);
                novoCliente.setEndereco(compra.getMoradaCliente());
                novoCliente.setTelefone(compra.getTelefoneCliente());
                novoCliente.setEmail(compra.getEmailCliente());

                if (empresaId != null) {
                    ao.co.hzconsultoria.efacturacao.model.Empresa empresa = new ao.co.hzconsultoria.efacturacao.model.Empresa();
                    empresa.setId(empresaId);
                    novoCliente.setEmpresa(empresa);
                }

                try {
                    ao.co.hzconsultoria.efacturacao.model.Cliente salvo = clienteRepository.save(novoCliente);
                    compra.setCliente(salvo);
                } catch (Exception e) {
                    compra.setCliente(null);
                }
            }
        }
    }

    @ResponseBody
    @GetMapping("/faturas/{filename}")
    public ResponseEntity<org.springframework.core.io.Resource> baixarFatura(@PathVariable String filename) {
        return baixarDocumentoDireto("faturas", filename);
    }

    @ResponseBody
    @GetMapping("/guias/{filename}")
    public ResponseEntity<org.springframework.core.io.Resource> baixarGuia(@PathVariable String filename) {
        return baixarDocumentoDireto("guias", filename);
    }

    @ResponseBody
    @GetMapping("/api/compras/{id}/pdf")
    public ResponseEntity<org.springframework.core.io.Resource> baixarPdfPorCompraId(
            @PathVariable Long id,
            @RequestParam(value = "download", required = false, defaultValue = "false") boolean download) {
        java.util.Optional<Compra> compraOpt = compraRepository.findById(id);
        if (!compraOpt.isPresent()) {
            return ResponseEntity.notFound().build();
        }
        java.util.List<Fatura> faturas = faturaRepository.findByCompra(compraOpt.get());
        if (faturas.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        faturas.sort((f1, f2) -> f2.getId().compareTo(f1.getId()));
        Fatura fatura = faturas.get(0);
        String relativePdf = fatura.getNumeroFatura() + ".pdf";
        java.io.File existingFile = new java.io.File("./uploads/faturas/" + relativePdf);
        if (!existingFile.exists() || existingFile.length() == 0) {
            try {
                faturaService.gerarPdfFatura(fatura,
                        org.springframework.context.i18n.LocaleContextHolder.getLocale());
            } catch (Exception e) {
                System.err.println("Erro ao gerar PDF sob demanda para compra " + id + ": " + e.getMessage());
            }
        }
        return baixarDocumentoDireto("faturas", relativePdf, download);
    }

    private ResponseEntity<org.springframework.core.io.Resource> baixarDocumentoDireto(String folder, String filename) {
        return baixarDocumentoDireto(folder, filename, false);
    }

    private ResponseEntity<org.springframework.core.io.Resource> baixarDocumentoDireto(
            String folder, String filename, boolean download) {
        try {
            // Nome seguro para o cabeçalho Content-Disposition (ex: FT_2026_1.pdf)
            String downloadName = filename.replace("\\", "/").replace("/", "_").replace(" ", "_");

            // Tentar múltiplos locais possíveis
            java.io.File file = new java.io.File("./uploads/" + folder + "/" + filename);
            if (!file.exists()) {
                file = new java.io.File("uploads/" + folder + "/" + filename);
            }
            if (!file.exists()) {
                file = new java.io.File("src/main/resources/static/uploads/" + folder + "/" + filename);
            }
            if (!file.exists()) {
                file = new java.io.File("src/main/resources/static/" + folder + "/" + filename);
            }
            if (!file.exists()) {
                file = new java.io.File("target/classes/static/uploads/" + folder + "/" + filename);
            }
            if (!file.exists()) {
                file = new java.io.File("target/classes/static/" + folder + "/" + filename);
            }
            if (!file.exists()) {
                return ResponseEntity.notFound().build();
            }
            String disposition = (download ? "attachment" : "inline") + "; filename=\"" + downloadName + "\"";
            org.springframework.core.io.Resource resource = new org.springframework.core.io.UrlResource(file.toURI());
            return ResponseEntity.ok()
                    .header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION, disposition)
                    .header(org.springframework.http.HttpHeaders.CONTENT_TYPE, "application/pdf")
                    .header(org.springframework.http.HttpHeaders.CACHE_CONTROL, "no-cache, no-store, must-revalidate")
                    .body(resource);
        } catch (java.net.MalformedURLException e) {
            return ResponseEntity.status(org.springframework.http.HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
    }
}