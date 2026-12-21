package ao.co.hzconsultoria.efacturacao.controller;

import ao.co.hzconsultoria.efacturacao.model.*;
import ao.co.hzconsultoria.efacturacao.repository.*;
import ao.co.hzconsultoria.efacturacao.service.ConfiguracaoSistemaService;
import ao.co.hzconsultoria.efacturacao.service.ConfiguracaoEmpresaService;
import ao.co.hzconsultoria.efacturacao.service.DynamicMailService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Controller
@RequestMapping("/configuracoes")
public class ConfiguracaoController {

    @Autowired
    private EmpresaRepository empresaRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private ImpostoRepository impostoRepository;
    @Autowired
    private SerieRepository serieRepository;
    @Autowired
    private MoedaRepository moedaRepository;
    @Autowired
    private MetodoPagamentoRepository metodoPagamentoRepository;
    @Autowired
    private TaxaRepository taxaRepository;
    @Autowired
    private RetencaoRepository retencaoRepository;
    @Autowired
    private ConfiguracaoAGTRepository configuracaoAGTRepository;
    @Autowired
    private RegimeFiscalRepository regimeFiscalRepository;
    @Autowired
    private PermissaoModuloRepository permissaoModuloRepository;
    @Autowired
    private EstabelecimentoRepository estabelecimentoRepository;
    @Autowired
    private MessageSource messageSource;
    @Autowired
    private ao.co.hzconsultoria.efacturacao.service.AgtService agtService;
    @Autowired
    private ConfiguracaoSistemaService cfgService;
    @Autowired
    private ConfiguracaoEmpresaService configuracaoEmpresaService;
    @Autowired
    private DynamicMailService dynamicMailService;
    @Autowired
    private org.springframework.security.crypto.password.PasswordEncoder passwordEncoder;
    @Autowired
    private ao.co.hzconsultoria.efacturacao.service.UserRegistrationService userRegistrationService;
    @Autowired
    private ao.co.hzconsultoria.efacturacao.service.PosService posService;
    @Autowired
    private ConfiguracaoPosRepository configuracaoPosRepository;

    @Value("${app.upload.logo.dir:./uploads/logo/}")
    private String logoUploadDir;

    @GetMapping("/empresa")
    public String empresa(Model model) {
        Long empresaId = ao.co.hzconsultoria.efacturacao.security.SecurityUtils.getCurrentEmpresaId();
        Empresa empresa = (empresaId != null) ? empresaRepository.findById(empresaId).orElse(new Empresa())
                : new Empresa();
        model.addAttribute("empresa", empresa);
        model.addAttribute("regimes", regimeFiscalRepository.findAll());
        if (empresaId != null) {
            model.addAttribute("estabelecimentos", estabelecimentoRepository.findByEmpresa_Id(empresaId));
            model.addAttribute("configEmpresa", configuracaoEmpresaService.obterConfiguracao(empresaId));
        } else {
            model.addAttribute("estabelecimentos", java.util.Collections.emptyList());
            model.addAttribute("configEmpresa", new ConfiguracaoEmpresa());
        }
        return "configuracoes/empresa";
    }

    @PostMapping("/empresa/salvar")
    public String salvarEmpresa(@ModelAttribute Empresa empresa,
            @RequestParam(value = "logoFile", required = false) MultipartFile logoFile,
            RedirectAttributes redirectAttributes) {
        Long currentEmpresaId = ao.co.hzconsultoria.efacturacao.security.SecurityUtils.getCurrentEmpresaId();
        if (empresa.getId() != null && !empresa.getId().equals(currentEmpresaId)) {
            return "redirect:/dashboard";
        }
        if (logoFile != null && !logoFile.isEmpty()) {
            try {
                Path uploadPath = Paths.get(logoUploadDir).toAbsolutePath().normalize();
                if (!Files.exists(uploadPath))
                    Files.createDirectories(uploadPath);
                String safeName = (logoFile.getOriginalFilename() != null)
                        ? logoFile.getOriginalFilename().replaceAll("[^a-zA-Z0-9._-]", "_")
                        : "logo";
                String fileName = "logo_empresa_" + currentEmpresaId + "_" + safeName;
                Path filePath = uploadPath.resolve(fileName);
                Files.copy(logoFile.getInputStream(), filePath, StandardCopyOption.REPLACE_EXISTING);
                empresa.setLogotipo("/uploads/logo/" + fileName);
            } catch (IOException e) {
                redirectAttributes.addFlashAttribute("erro", "Erro ao carregar logotipo: " + e.getMessage());
            }
        }
        empresaRepository.save(empresa);
        redirectAttributes.addFlashAttribute("mensagem",
                messageSource.getMessage("msg.sucesso.salvo", null, LocaleContextHolder.getLocale()));
        return "redirect:/configuracoes/empresa";
    }

    @GetMapping("/utilizadores")
    public String utilizadores(Model model) {
        Long empresaId = ao.co.hzconsultoria.efacturacao.security.SecurityUtils.getCurrentEmpresaId();
        org.springframework.security.core.Authentication auth = org.springframework.security.core.context.SecurityContextHolder
                .getContext().getAuthentication();
        boolean isSuperAdmin = auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_SUPERADMIN"));
        if (isSuperAdmin) {
            model.addAttribute("utilizadores", userRepository.findAll());
            model.addAttribute("estabelecimentos", estabelecimentoRepository.findAll());
        } else {
            model.addAttribute("utilizadores", userRepository.findByEmpresa_Id(empresaId));
            model.addAttribute("estabelecimentos", estabelecimentoRepository.findByEmpresa_Id(empresaId));
        }
        model.addAttribute("novoUsuario", new User());
        model.addAttribute("isSuperAdmin", isSuperAdmin);
        return "configuracoes/utilizadores";
    }

    @PostMapping("/utilizadores/salvar")
    public String salvarUsuario(@ModelAttribute User user,
            @RequestParam(value = "estabelecimentoIds", required = false) List<Long> estabelecimentoIds,
            RedirectAttributes redirectAttributes) {
        Long empresaId = ao.co.hzconsultoria.efacturacao.security.SecurityUtils.getCurrentEmpresaId();
        Empresa empresa = (empresaId != null) ? empresaRepository.findById(empresaId).orElse(null) : null;
        if ("SUPERADMIN".equals(user.getRole()))
            user.setRole("OPERADOR");
        boolean isNew = (user.getId() == null);
        if (!isNew) {
            User existing = userRepository.findById(user.getId()).orElse(null);
            if (existing != null) {
                existing.setNome(user.getNome());
                existing.setEmail(user.getEmail());
                existing.setLogin(user.getLogin());
                existing.setRole(user.getRole());
                existing.setAtivo(user.isAtivo());
                existing.setEmpresa(empresa);
                if (user.getSenha() != null && !user.getSenha().isEmpty() && !user.getSenha().startsWith("$2a$"))
                    existing.setSenha(passwordEncoder.encode(user.getSenha()));
                if (estabelecimentoIds != null && !estabelecimentoIds.isEmpty())
                    existing.setEstabelecimentos(
                            new java.util.HashSet<>(estabelecimentoRepository.findAllById(estabelecimentoIds)));
                userRepository.save(existing);
            }
        } else {
            if (user.getLogin() != null && !user.getLogin().isEmpty()) {
                if (userRepository.findByLogin(user.getLogin()).isPresent()) {
                    redirectAttributes.addFlashAttribute("erro",
                            "Erro: O login '" + user.getLogin() + "' já está em uso.");
                    return "redirect:/configuracoes/utilizadores";
                }
            }
            user.setEmpresa(empresa);
            String senhaAleatoria = userRegistrationService.gerarSenhaAleatoria();
            user.setSenha(passwordEncoder.encode(senhaAleatoria));
            user.setForcarAlteracaoSenha(true);
            if (estabelecimentoIds != null && !estabelecimentoIds.isEmpty())
                user.setEstabelecimentos(
                        new java.util.HashSet<>(estabelecimentoRepository.findAllById(estabelecimentoIds)));
            userRepository.save(user);
            userRegistrationService.enviarCredenciaisPorEmail(user, senhaAleatoria);
        }
        redirectAttributes.addFlashAttribute("mensagem",
                messageSource.getMessage("msg.sucesso.operacao", null, LocaleContextHolder.getLocale()));
        return "redirect:/configuracoes/utilizadores";
    }

    @GetMapping("/utilizadores/eliminar/{id}")
    public String eliminarUsuario(@PathVariable Long id, RedirectAttributes redirectAttributes) {
        Long empresaId = ao.co.hzconsultoria.efacturacao.security.SecurityUtils.getCurrentEmpresaId();
        User user = userRepository.findById(id).orElse(null);
        if (user != null && user.getEmpresa() != null && user.getEmpresa().getId().equals(empresaId)) {
            userRepository.deleteById(id);
            redirectAttributes.addFlashAttribute("mensagem",
                    messageSource.getMessage("msg.sucesso.removido", null, LocaleContextHolder.getLocale()));
        }
        return "redirect:/configuracoes/utilizadores";
    }

    @GetMapping("/impostos")
    public String impostos(Model model) {
        return "redirect:/configuracoes/fiscais/impostos";
    }

    @PostMapping("/impostos/salvar")
    public String salvarImposto(@ModelAttribute Imposto imposto, RedirectAttributes redirectAttributes) {
        impostoRepository.save(imposto);
        redirectAttributes.addFlashAttribute("mensagem",
                messageSource.getMessage("msg.sucesso.operacao", null, LocaleContextHolder.getLocale()));
        return "redirect:/configuracoes/fiscais/impostos";
    }

    @GetMapping("/impostos/eliminar/{id}")
    public String eliminarImposto(@PathVariable Long id, RedirectAttributes redirectAttributes) {
        impostoRepository.deleteById(id);
        redirectAttributes.addFlashAttribute("mensagem",
                messageSource.getMessage("msg.sucesso.removido", null, LocaleContextHolder.getLocale()));
        return "redirect:/configuracoes/fiscais/impostos";
    }

    @GetMapping("/series")
    public String series(Model model) {
        Long empresaId = ao.co.hzconsultoria.efacturacao.security.SecurityUtils.getCurrentEmpresaId();
        model.addAttribute("series", serieRepository.findByEmpresa_Id(empresaId));
        model.addAttribute("novaSerie", new Serie());
        return "configuracoes/series";
    }

    @PostMapping("/series/salvar")
    public String salvarSerie(@ModelAttribute Serie serie, RedirectAttributes redirectAttributes) {
        Long empresaId = ao.co.hzconsultoria.efacturacao.security.SecurityUtils.getCurrentEmpresaId();
        Empresa empresa = (empresaId != null) ? empresaRepository.findById(empresaId).orElse(null) : null;
        serie.setEmpresa(empresa);
        serieRepository.save(serie);
        redirectAttributes.addFlashAttribute("mensagem",
                messageSource.getMessage("msg.sucesso.operacao", null, LocaleContextHolder.getLocale()));
        return "redirect:/configuracoes/series";
    }

    @GetMapping("/series/eliminar/{id}")
    public String eliminarSerie(@PathVariable Long id, RedirectAttributes redirectAttributes) {
        Long empresaId = ao.co.hzconsultoria.efacturacao.security.SecurityUtils.getCurrentEmpresaId();
        Serie serie = serieRepository.findById(id).orElse(null);
        if (serie != null && serie.getEmpresa() != null && serie.getEmpresa().getId().equals(empresaId)) {
            serieRepository.deleteById(id);
            redirectAttributes.addFlashAttribute("mensagem",
                    messageSource.getMessage("msg.sucesso.removido", null, LocaleContextHolder.getLocale()));
        }
        return "redirect:/configuracoes/series";
    }

    @GetMapping("/moedas")
    public String moedas(Model model) {
        model.addAttribute("moedas", moedaRepository.findAll());
        model.addAttribute("novaMoeda", new Moeda());
        return "configuracoes/moedas";
    }

    @PostMapping("/moedas/salvar")
    public String salvarMoeda(@ModelAttribute Moeda moeda, RedirectAttributes redirectAttributes) {
        moedaRepository.save(moeda);
        redirectAttributes.addFlashAttribute("mensagem",
                messageSource.getMessage("msg.sucesso.operacao", null, LocaleContextHolder.getLocale()));
        return "redirect:/configuracoes/moedas";
    }

    @GetMapping("/moedas/eliminar/{id}")
    public String eliminarMoeda(@PathVariable Long id, RedirectAttributes redirectAttributes) {
        moedaRepository.deleteById(id);
        redirectAttributes.addFlashAttribute("mensagem",
                messageSource.getMessage("msg.sucesso.removido", null, LocaleContextHolder.getLocale()));
        return "redirect:/configuracoes/moedas";
    }

    @GetMapping("/pagamentos")
    public String pagamentos(Model model) {
        model.addAttribute("metodos", metodoPagamentoRepository.findAll());
        model.addAttribute("novoMetodo", new MetodoPagamento());
        return "configuracoes/pagamentos";
    }

    @PostMapping("/pagamentos/salvar")
    public String salvarPagamento(@ModelAttribute MetodoPagamento metodo, RedirectAttributes redirectAttributes) {
        metodoPagamentoRepository.save(metodo);
        redirectAttributes.addFlashAttribute("mensagem",
                messageSource.getMessage("msg.sucesso.operacao", null, LocaleContextHolder.getLocale()));
        return "redirect:/configuracoes/pagamentos";
    }

    @GetMapping("/pagamentos/eliminar/{id}")
    public String eliminarPagamento(@PathVariable Long id, RedirectAttributes redirectAttributes) {
        metodoPagamentoRepository.deleteById(id);
        redirectAttributes.addFlashAttribute("mensagem",
                messageSource.getMessage("msg.sucesso.removido", null, LocaleContextHolder.getLocale()));
        return "redirect:/configuracoes/pagamentos";
    }

    @GetMapping("/comunicacao-agt")
    public String comunicacaoAgt(Model model) {
        List<ConfiguracaoAGT> cfgs = configuracaoAGTRepository.findAll();
        model.addAttribute("config", cfgs.isEmpty() ? new ConfiguracaoAGT() : cfgs.get(0));
        return "configuracoes/comunicacao-agt";
    }

    @PostMapping("/comunicacao-agt/salvar")
    public String salvarComunicacaoAgt(@ModelAttribute ConfiguracaoAGT config, RedirectAttributes redirectAttributes) {
        configuracaoAGTRepository.save(config);
        redirectAttributes.addFlashAttribute("mensagem",
                messageSource.getMessage("msg.sucesso.operacao", null, LocaleContextHolder.getLocale()));
        return "redirect:/configuracoes/comunicacao-agt";
    }

    @PostMapping("/comunicacao-agt/testar")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> testarConexaoAgt(@RequestBody Map<String, String> payload) {
        String urlApi = payload.get("urlApi");
        String token = payload.get("token");
        if (urlApi == null || urlApi.trim().isEmpty()) {
            Map<String, Object> err = new HashMap<>();
            err.put("sucesso", false);
            err.put("mensagem",
                    messageSource.getMessage("config.agt.teste.falha_url", null, LocaleContextHolder.getLocale()));
            return ResponseEntity.badRequest().contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                    .body(err);
        }
        Map<String, Object> resultado = agtService.pingAgt(urlApi, token);
        return ResponseEntity.ok().contentType(org.springframework.http.MediaType.APPLICATION_JSON).body(resultado);
    }

    @GetMapping("/servidor")
    public String servidor(Model model) {
        return "redirect:/configuracoes/geral?tab=servidor";
    }

    @PostMapping("/servidor/salvar")
    public String salvarServidor(@ModelAttribute ConfiguracaoServidor cfg, RedirectAttributes ra) {
        Long empresaId = ao.co.hzconsultoria.efacturacao.security.SecurityUtils.getCurrentEmpresaId();
        if (empresaId != null) {
            ConfiguracaoEmpresa config = configuracaoEmpresaService.obterConfiguracao(empresaId);
            config.setServidorPorta(cfg.getPorta());
            config.setServidorHostname(cfg.getHostname());
            config.setServidorBaseUrl(cfg.getBaseUrl());
            config.setServidorProxyHabilitado(cfg.isProxyHabilitado());
            config.setServidorProxyHost(cfg.getProxyHost());
            config.setServidorProxyPorta(cfg.getProxyPorta());
            config.setServidorCorsOrigens(cfg.getCorsOrigensPermitidas());
            configuracaoEmpresaService.salvarConfiguracao(config);
        } else {
            cfgService.saveServidor(cfg);
        }
        ra.addFlashAttribute("mensagem",
                messageSource.getMessage("msg.sucesso.operacao", null, LocaleContextHolder.getLocale()));
        return "redirect:/configuracoes/geral?tab=servidor";
    }

    @GetMapping("/email")
    public String email(Model model) {
        return "redirect:/configuracoes/geral?tab=email";
    }

    @PostMapping("/email/salvar")
    public String salvarEmail(@ModelAttribute ConfiguracaoEmail cfg, RedirectAttributes ra) {
        Long empresaId = ao.co.hzconsultoria.efacturacao.security.SecurityUtils.getCurrentEmpresaId();
        if (empresaId != null) {
            configuracaoEmpresaService.atualizarConfiguracaoEmail(empresaId, cfg.getSmtpHost(), cfg.getSmtpPorta(),
                    cfg.getSmtpUsername(), cfg.getSmtpPassword(), cfg.getSegurancaTipo(), cfg.getEmailRemetente(),
                    cfg.getNomeRemetente());
        } else {
            cfgService.saveEmail(cfg);
        }
        ra.addFlashAttribute("mensagem",
                messageSource.getMessage("msg.sucesso.operacao", null, LocaleContextHolder.getLocale()));
        return "redirect:/configuracoes/geral?tab=email";
    }

    @PostMapping("/email/testar")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> testarEmail(@RequestBody Map<String, String> payload) {
        Map<String, Object> result = new HashMap<>();
        String dest = payload.get("emailDestino");
        if (dest == null || dest.isEmpty()) {
            result.put("sucesso", false);
            result.put("mensagem", "Email não informado.");
            return ResponseEntity.badRequest().contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                    .body(result);
        }
        try {
            Long empresaId = ao.co.hzconsultoria.efacturacao.security.SecurityUtils.getCurrentEmpresaId();
            dynamicMailService.enviarEmail(empresaId, dest, "Teste - Kwanza ERP", "Configuração de email OK.");
            result.put("sucesso", true);
            result.put("mensagem", "Email enviado para " + dest);
        } catch (Exception e) {
            result.put("sucesso", false);
            String erroMsg = (e.getMessage() != null) ? e.getMessage() : e.toString();
            if (erroMsg.contains("534-5.7.9") || erroMsg.contains("Application-specific password required") || erroMsg.contains("InvalidSecondFactor")) {
                erroMsg = "Erro de Autenticação (Gmail / Google):\n\n"
                        + "O Google exige uma 'Palavra-passe de aplicação' (App Password) para envio de emails via SMTP quando a autenticação de dois fatores está ativa.\n\n"
                        + "Passos para resolver:\n"
                        + "1. Aceda às definições da sua Conta Google (myaccount.google.com)\n"
                        + "2. Ative a 'Verificação em duas etapas' na secção Segurança\n"
                        + "3. Pesquise por 'Palavras-passe de aplicação' (App Passwords) e crie um código para 'Correio'\n"
                        + "4. Copie a palavra-passe de 16 caracteres gerada e cole-a no campo 'Palavra-passe SMTP' do Kwanza ERP.";
            } else {
                erroMsg = "Erro: " + erroMsg;
            }
            result.put("mensagem", erroMsg);
        }
        return ResponseEntity.ok().contentType(org.springframework.http.MediaType.APPLICATION_JSON).body(result);
    }

    @GetMapping("/banco-dados")
    public String bancoDados(Model model) {
        return "redirect:/configuracoes/geral?tab=banco-dados";
    }

    @PostMapping("/banco-dados/salvar")
    public String salvarBancoDados(@ModelAttribute ConfiguracaoDatabase cfg, RedirectAttributes ra) {
        Long empresaId = ao.co.hzconsultoria.efacturacao.security.SecurityUtils.getCurrentEmpresaId();
        if (empresaId != null) {
            ConfiguracaoEmpresa config = configuracaoEmpresaService.obterConfiguracao(empresaId);
            config.setDbTipoBD(cfg.getTipoBD());
            config.setDbConnectionTimeout(cfg.getConnectionTimeout());
            config.setDbQueryTimeout(cfg.getQueryTimeout());
            config.setDbPoolMin(cfg.getPoolMin());
            config.setDbPoolMax(cfg.getPoolMax());
            config.setDbIdleTimeout(cfg.getIdleTimeout());
            config.setDbMaxLifetime(cfg.getMaxLifetime());
            config.setDbSchema(cfg.getSchema());
            configuracaoEmpresaService.salvarConfiguracao(config);
        } else {
            cfgService.saveDatabase(cfg);
        }
        ra.addFlashAttribute("mensagem",
                messageSource.getMessage("msg.sucesso.operacao", null, LocaleContextHolder.getLocale()));
        return "redirect:/configuracoes/geral?tab=banco-dados";
    }

    @GetMapping("/storage")
    public String storage(Model model) {
        return "redirect:/configuracoes/geral?tab=storage";
    }

    @PostMapping("/storage/salvar")
    public String salvarStorage(@ModelAttribute ConfiguracaoStorage cfg, RedirectAttributes ra) {
        Long empresaId = ao.co.hzconsultoria.efacturacao.security.SecurityUtils.getCurrentEmpresaId();
        if (empresaId != null) {
            ConfiguracaoEmpresa config = configuracaoEmpresaService.obterConfiguracao(empresaId);
            config.setStorageTipo(cfg.getTipoStorage());
            config.setStorageCaminhoBase(cfg.getCaminhoBase());
            config.setStorageTamanhoMaxFicheiro(cfg.getTamanhoMaxFicheiro());
            config.setStorageTamanhoMaxRequest(cfg.getTamanhoMaxRequest());
            config.setStorageEstrategiaBackup(cfg.getEstrategiaBackup());
            config.setStorageCloudProvider(cfg.getCloudProvider());
            config.setStorageCloudBucket(cfg.getCloudBucket());
            config.setStorageCloudRegion(cfg.getCloudRegion());
            configuracaoEmpresaService.salvarConfiguracao(config);
        } else {
            cfgService.saveStorage(cfg);
        }
        ra.addFlashAttribute("mensagem",
                messageSource.getMessage("msg.sucesso.operacao", null, LocaleContextHolder.getLocale()));
        return "redirect:/configuracoes/geral?tab=storage";
    }

    @GetMapping("/seguranca")
    public String seguranca(Model model) {
        return "redirect:/configuracoes/geral?tab=seguranca";
    }

    private void aplicarRegrasNivelSeguranca(ConfiguracaoSeguranca cfg) {
        if (cfg == null || cfg.getPoliticaPassword() == null) return;
        String nivel = cfg.getPoliticaPassword().trim().toUpperCase();
        if ("MEDIA".equals(nivel)) {
            cfg.setRequireUppercase(true);
            cfg.setRequireNumbers(true);
        } else if ("FORTE".equals(nivel)) {
            cfg.setRequireUppercase(true);
            cfg.setRequireNumbers(true);
            cfg.setRequireSpecialChars(true);
        }
    }

    @PostMapping("/seguranca/salvar")
    public String salvarSeguranca(@ModelAttribute ConfiguracaoSeguranca cfg, RedirectAttributes ra) {
        aplicarRegrasNivelSeguranca(cfg);
        Long empresaId = ao.co.hzconsultoria.efacturacao.security.SecurityUtils.getCurrentEmpresaId();
        if (empresaId != null) {
            ConfiguracaoEmpresa config = configuracaoEmpresaService.obterConfiguracao(empresaId);
            config.setSegTempoExpiracaoSessao(cfg.getTempoExpiracaoSessao());
            config.setSegTentativasLoginMax(cfg.getTentativasLoginMax());
            config.setSegLockoutDuracao(cfg.getLockoutDuracao());
            config.setSegPoliticaPassword(cfg.getPoliticaPassword());
            config.setSegComprimentoMinPassword(cfg.getComprimentoMinPassword());
            config.setSegTwoFactorAtivo(cfg.isTwoFactorAtivo());
            config.setSegRequireUppercase(cfg.isRequireUppercase());
            config.setSegRequireNumbers(cfg.isRequireNumbers());
            config.setSegRequireSpecialChars(cfg.isRequireSpecialChars());
            config.setSegIpWhitelist(cfg.getIpWhitelist());
            config.setSegLogAcessosAtivo(cfg.isLogAcessosAtivo());
            configuracaoEmpresaService.salvarConfiguracao(config);
        } else {
            cfgService.saveSeguranca(cfg);
        }
        ra.addFlashAttribute("mensagem",
                messageSource.getMessage("msg.sucesso.operacao", null, LocaleContextHolder.getLocale()));
        return "redirect:/configuracoes/geral?tab=seguranca";
    }

    @GetMapping("/geral")
    public String geral(@RequestParam(name = "empresaId", required = false) Long empresaIdParam, Model model) {
        boolean isSuperAdmin = ao.co.hzconsultoria.efacturacao.security.SecurityUtils.isSuperAdmin();
        Long empresaId = ao.co.hzconsultoria.efacturacao.security.SecurityUtils.getCurrentEmpresaId();
        // SuperAdmin sem empresa na sessão pode usar o parâmetro ou a primeira empresa do sistema
        if (empresaId == null && isSuperAdmin) {
            if (empresaIdParam != null) {
                empresaId = empresaIdParam;
            } else {
                List<Empresa> todas = empresaRepository.findAll();
                if (!todas.isEmpty()) empresaId = todas.get(0).getId();
            }
        }
        if (empresaId != null) {
            ConfiguracaoEmpresa config = configuracaoEmpresaService.obterConfiguracao(empresaId);
            Sistema s = new Sistema();
            s.setNome(config.getSistemaNome());
            s.setVersao(config.getSistemaVersao());
            s.setEmailSuporte(config.getSistemaEmailSuporte());
            s.setBackup(config.isSistemaBackup());
            s.setTema(config.getSistemaTema());
            s.setExibirDatasValidade(config.isExibirDatasValidade());
            s.setLogotipo(config.getSistemaLogotipo() != null ? config.getSistemaLogotipo() : "/img/logo.png");
            model.addAttribute("sistema", s);
        } else {
            model.addAttribute("sistema", cfgService.getSistema());
        }

        // Email Config
        if (empresaId != null) {
            ConfiguracaoEmpresa config = configuracaoEmpresaService.obterConfiguracao(empresaId);
            ConfiguracaoEmail cfg = new ConfiguracaoEmail();
            cfg.setSmtpHost(config.getEmailSmtpHost());
            cfg.setSmtpPorta(config.getEmailSmtpPorta());
            cfg.setSmtpUsername(config.getEmailSmtpUsername());
            cfg.setSmtpPassword(config.getEmailSmtpPassword());
            cfg.setSegurancaTipo(config.getEmailSegurancaTipo());
            cfg.setEmailRemetente(config.getEmailRemetente());
            cfg.setNomeRemetente(config.getEmailNomeRemetente());
            model.addAttribute("emailCfg", cfg);
        } else {
            model.addAttribute("emailCfg", cfgService.getEmail());
        }

        // Servidor Config
        if (empresaId != null) {
            ConfiguracaoEmpresa config = configuracaoEmpresaService.obterConfiguracao(empresaId);
            ConfiguracaoServidor s = new ConfiguracaoServidor();
            s.setPorta(config.getServidorPorta());
            s.setHostname(config.getServidorHostname());
            s.setBaseUrl(config.getServidorBaseUrl());
            s.setProxyHabilitado(config.isServidorProxyHabilitado());
            s.setProxyHost(config.getServidorProxyHost());
            s.setProxyPorta(config.getServidorProxyPorta());
            s.setCorsOrigensPermitidas(config.getServidorCorsOrigens());
            model.addAttribute("servidorCfg", s);
        } else {
            model.addAttribute("servidorCfg", cfgService.getServidor());
        }

        // Storage Config
        if (empresaId != null) {
            ConfiguracaoEmpresa config = configuracaoEmpresaService.obterConfiguracao(empresaId);
            ConfiguracaoStorage s = new ConfiguracaoStorage();
            s.setTipoStorage(config.getStorageTipo());
            s.setCaminhoBase(config.getStorageCaminhoBase());
            s.setTamanhoMaxFicheiro(config.getStorageTamanhoMaxFicheiro());
            s.setTamanhoMaxRequest(config.getStorageTamanhoMaxRequest());
            s.setEstrategiaBackup(config.getStorageEstrategiaBackup());
            s.setCloudProvider(config.getStorageCloudProvider());
            s.setCloudBucket(config.getStorageCloudBucket());
            s.setCloudRegion(config.getStorageCloudRegion());
            model.addAttribute("storageCfg", s);
        } else {
            model.addAttribute("storageCfg", cfgService.getStorage());
        }

        // Database Config
        if (empresaId != null) {
            ConfiguracaoEmpresa config = configuracaoEmpresaService.obterConfiguracao(empresaId);
            ConfiguracaoDatabase d = new ConfiguracaoDatabase();
            d.setTipoBD(config.getDbTipoBD());
            d.setConnectionTimeout(config.getDbConnectionTimeout());
            d.setQueryTimeout(config.getDbQueryTimeout());
            d.setPoolMin(config.getDbPoolMin());
            d.setPoolMax(config.getDbPoolMax());
            d.setIdleTimeout(config.getDbIdleTimeout());
            d.setMaxLifetime(config.getDbMaxLifetime());
            d.setSchema(config.getDbSchema());
            model.addAttribute("databaseCfg", d);
        } else {
            model.addAttribute("databaseCfg", cfgService.getDatabase());
        }

        // Seguranca Config
        if (empresaId != null) {
            ConfiguracaoEmpresa config = configuracaoEmpresaService.obterConfiguracao(empresaId);
            ConfiguracaoSeguranca s = new ConfiguracaoSeguranca();
            s.setTempoExpiracaoSessao(config.getSegTempoExpiracaoSessao());
            s.setTentativasLoginMax(config.getSegTentativasLoginMax());
            s.setLockoutDuracao(config.getSegLockoutDuracao());
            s.setPoliticaPassword(config.getSegPoliticaPassword());
            s.setComprimentoMinPassword(config.getSegComprimentoMinPassword());
            s.setTwoFactorAtivo(config.isSegTwoFactorAtivo());
            s.setRequireUppercase(config.isSegRequireUppercase());
            s.setRequireNumbers(config.isSegRequireNumbers());
            s.setRequireSpecialChars(config.isSegRequireSpecialChars());
            s.setIpWhitelist(config.getSegIpWhitelist());
            s.setLogAcessosAtivo(config.isSegLogAcessosAtivo());
            aplicarRegrasNivelSeguranca(s);
            model.addAttribute("segurancaCfg", s);
        } else {
            ConfiguracaoSeguranca s = cfgService.getSeguranca();
            aplicarRegrasNivelSeguranca(s);
            model.addAttribute("segurancaCfg", s);
        }

        // Modo Restauração Config
        Empresa eAtual = (empresaId != null) ? empresaRepository.findById(empresaId).orElse(null) : null;
        ConfiguracaoPos posCfg = posService.obterOuCriarConfiguracaoPos(eAtual);
        model.addAttribute("modoRestauracaoAtivo", posCfg.getModoRestauracaoAtivo());
        // Passar o empresaId ao template para o POST conseguir identificar a empresa
        model.addAttribute("empresaIdContext", empresaId);

        return "configuracoes/geral";
    }

    @PostMapping("/geral/salvar")
    public String salvarSistema(@ModelAttribute Sistema sistema,
            @RequestParam(name = "modoRestauracaoAtivo", required = false, defaultValue = "false") Boolean modoRestauracaoAtivo,
            @RequestParam(name = "empresaIdContext", required = false) Long empresaIdContext,
            RedirectAttributes redirectAttributes) {
        boolean isSuperAdmin = ao.co.hzconsultoria.efacturacao.security.SecurityUtils.isSuperAdmin();
        Long empresaId = ao.co.hzconsultoria.efacturacao.security.SecurityUtils.getCurrentEmpresaId();
        // SuperAdmin sem empresa na sessão usa o contexto enviado pelo formulário
        if (empresaId == null && isSuperAdmin) {
            if (empresaIdContext != null) {
                empresaId = empresaIdContext;
            } else {
                List<Empresa> todas = empresaRepository.findAll();
                if (!todas.isEmpty()) empresaId = todas.get(0).getId();
            }
        }
        Empresa e = (empresaId != null) ? empresaRepository.findById(empresaId).orElse(null) : null;
        if (isSuperAdmin) {
            // SuperAdmin pode alterar mesmo que a empresa venha de findAll()
            // Se empresa for null (sistema sem empresas), criar config genérica de fallback
            if (e != null) {
                ConfiguracaoPos posCfg = posService.obterOuCriarConfiguracaoPos(e);
                posCfg.setModoRestauracaoAtivo(modoRestauracaoAtivo);
                configuracaoPosRepository.save(posCfg);
            }
        }

        if (empresaId != null) {
            ConfiguracaoEmpresa config = configuracaoEmpresaService.obterConfiguracao(empresaId);
            config.setSistemaNome(sistema.getNome());
            config.setSistemaVersao(sistema.getVersao());
            config.setSistemaEmailSuporte(sistema.getEmailSuporte());
            config.setSistemaBackup(sistema.isBackup());
            config.setSistemaTema(sistema.getTema());
            config.setExibirDatasValidade(sistema.isExibirDatasValidade());
            configuracaoEmpresaService.salvarConfiguracao(config);
        } else {
            cfgService.saveSistema(sistema);
        }
        redirectAttributes.addFlashAttribute("mensagem",
                messageSource.getMessage("msg.sucesso.operacao", null, LocaleContextHolder.getLocale()));
        return "redirect:/configuracoes/geral?tab=geral";
    }

    @GetMapping("/fiscais/impostos")
    public String fiscaisImpostos(Model model) {
        model.addAttribute("impostos", impostoRepository.findAll());
        model.addAttribute("novoImposto", new Imposto());
        return "configuracoes/fiscais/impostos";
    }

    @PostMapping("/fiscais/impostos/salvar")
    public String salvarImpostoFiscal(@ModelAttribute Imposto imposto, RedirectAttributes redirectAttributes) {
        impostoRepository.save(imposto);
        redirectAttributes.addFlashAttribute("mensagem",
                messageSource.getMessage("msg.sucesso.operacao", null, LocaleContextHolder.getLocale()));
        return "redirect:/configuracoes/fiscais/impostos";
    }

    @GetMapping("/fiscais/impostos/eliminar/{id}")
    public String eliminarImpostoFiscal(@PathVariable Long id, RedirectAttributes redirectAttributes) {
        impostoRepository.deleteById(id);
        redirectAttributes.addFlashAttribute("mensagem",
                messageSource.getMessage("msg.sucesso.removido", null, LocaleContextHolder.getLocale()));
        return "redirect:/configuracoes/fiscais/impostos";
    }

    @GetMapping("/fiscais/taxas")
    public String fiscaisTaxas(Model model) {
        model.addAttribute("taxas", taxaRepository.findAll());
        model.addAttribute("novaTaxa", new Taxa());
        return "configuracoes/fiscais/taxas";
    }

    @PostMapping("/fiscais/taxas/salvar")
    public String salvarTaxa(@ModelAttribute Taxa taxa, RedirectAttributes redirectAttributes) {
        taxaRepository.save(taxa);
        redirectAttributes.addFlashAttribute("mensagem",
                messageSource.getMessage("msg.sucesso.operacao", null, LocaleContextHolder.getLocale()));
        return "redirect:/configuracoes/fiscais/taxas";
    }

    @GetMapping("/fiscais/taxas/eliminar/{id}")
    public String eliminarTaxa(@PathVariable Long id, RedirectAttributes redirectAttributes) {
        taxaRepository.deleteById(id);
        redirectAttributes.addFlashAttribute("mensagem",
                messageSource.getMessage("msg.sucesso.removido", null, LocaleContextHolder.getLocale()));
        return "redirect:/configuracoes/fiscais/taxas";
    }

    @GetMapping("/fiscais/regime-fiscal")
    public String fiscaisRegime(Model model) {
        if (regimeFiscalRepository.count() == 0) {
            regimeFiscalRepository.save(new RegimeFiscal("Regime Geral", "GERAL",
                    "Para empresas com faturação superior a 350 Milhões de Kwanzas.", "fas fa-balance-scale"));
            regimeFiscalRepository.save(new RegimeFiscal("Regime Simplificado", "SIMPLIFICADO",
                    "Para PMEs com faturação entre 10 e 350 milhões de Kwanzas", "fas fa-shield-alt"));
            regimeFiscalRepository.save(new RegimeFiscal("Regime de Exclusão", "EXCLUSAO",
                    "Para negócios menores, com faturação inferior a 10 milhões de Kwanzas", "fas fa-ban"));
        }
        Long empresaId = ao.co.hzconsultoria.efacturacao.security.SecurityUtils.getCurrentEmpresaId();
        Empresa empresa = (empresaId != null) ? empresaRepository.findById(empresaId).orElse(new Empresa())
                : new Empresa();
        model.addAttribute("empresa", empresa);
        model.addAttribute("regimes", regimeFiscalRepository.findAll());
        model.addAttribute("novoRegime", new RegimeFiscal());
        model.addAttribute("todosImpostos", impostoRepository.findAll());
        return "configuracoes/fiscais/regime_fiscal";
    }

    @PostMapping("/fiscais/regime-fiscal/salvar")
    public String salvarRegimeFiscal(@RequestParam String regime, RedirectAttributes redirectAttributes) {
        Long empresaId = ao.co.hzconsultoria.efacturacao.security.SecurityUtils.getCurrentEmpresaId();
        if (empresaId != null) {
            Empresa e = empresaRepository.findById(empresaId).orElse(null);
            if (e != null) {
                e.setRegimeFiscal(regime);
                empresaRepository.save(e);
                redirectAttributes.addFlashAttribute("mensagem", "Regime Fiscal atualizado!");
            }
        }
        return "redirect:/configuracoes/fiscais/regime-fiscal";
    }

    @PostMapping("/fiscais/regime-fiscal/adicionar")
    public String salvarNovoRegime(@ModelAttribute RegimeFiscal regimeFiscal, RedirectAttributes redirectAttributes) {
        regimeFiscalRepository.save(regimeFiscal);
        redirectAttributes.addFlashAttribute("mensagem", "Regime adicionado!");
        return "redirect:/configuracoes/fiscais/regime-fiscal";
    }

    @PostMapping("/fiscais/regime-fiscal/associar-impostos")
    public String associarImpostosRegime(@RequestParam Long regimeId,
            @RequestParam(value = "impostoIds", required = false) List<Long> impostoIds,
            RedirectAttributes redirectAttributes) {
        RegimeFiscal regime = regimeFiscalRepository.findById(regimeId).orElse(null);
        if (regime != null) {
            regime.getImpostos().clear();
            if (impostoIds != null && !impostoIds.isEmpty()) {
                List<Imposto> impostosSelecionados = impostoRepository.findAllById(impostoIds);
                regime.getImpostos().addAll(impostosSelecionados);
            }
            regimeFiscalRepository.save(regime);
            redirectAttributes.addFlashAttribute("mensagem", "Impostos associados com sucesso ao regime " + regime.getNome() + "!");
        } else {
            redirectAttributes.addFlashAttribute("erro", "Regime fiscal não encontrado.");
        }
        return "redirect:/configuracoes/fiscais/regime-fiscal";
    }

    @GetMapping("/fiscais/retencoes")
    public String fiscaisRetencoes(Model model) {
        model.addAttribute("retencoes", retencaoRepository.findAll());
        model.addAttribute("novaRetencao", new Retencao());
        return "configuracoes/fiscais/retencoes";
    }

    @PostMapping("/fiscais/retencoes/salvar")
    public String salvarRetencao(@ModelAttribute Retencao retencao, RedirectAttributes redirectAttributes) {
        retencaoRepository.save(retencao);
        redirectAttributes.addFlashAttribute("mensagem",
                messageSource.getMessage("msg.sucesso.operacao", null, LocaleContextHolder.getLocale()));
        return "redirect:/configuracoes/fiscais/retencoes";
    }

    @GetMapping("/fiscais/retencoes/eliminar/{id}")
    public String eliminarRetencao(@PathVariable Long id, RedirectAttributes redirectAttributes) {
        retencaoRepository.deleteById(id);
        redirectAttributes.addFlashAttribute("mensagem",
                messageSource.getMessage("msg.sucesso.removido", null, LocaleContextHolder.getLocale()));
        return "redirect:/configuracoes/fiscais/retencoes";
    }

    private boolean carregarModeloEstabelecimentos(Model model, Estabelecimento formEstabelecimento, boolean showForm) {
        Long empresaId = ao.co.hzconsultoria.efacturacao.security.SecurityUtils.getCurrentEmpresaId();
        boolean isSuperAdmin = ao.co.hzconsultoria.efacturacao.security.SecurityUtils.isSuperAdmin();
        if (isSuperAdmin) {
            model.addAttribute("estabelecimentos", estabelecimentoRepository.findAll());
            model.addAttribute("empresas", empresaRepository.findAll());
        } else {
            model.addAttribute("estabelecimentos", estabelecimentoRepository.findByEmpresa_Id(empresaId));
        }
        model.addAttribute("novoEstabelecimento", formEstabelecimento);
        model.addAttribute("isSuperAdmin", isSuperAdmin);
        model.addAttribute("showForm", showForm);
        return isSuperAdmin;
    }

    @GetMapping("/estabelecimentos")
    public String estabelecimentos(Model model) {
        carregarModeloEstabelecimentos(model, new Estabelecimento(), false);
        return "configuracoes/estabelecimentos";
    }

    @GetMapping("/estabelecimentos/editar/{id}")
    public String editarEstabelecimento(@PathVariable Long id, Model model, RedirectAttributes redirectAttributes) {
        Long currentEmpresaId = ao.co.hzconsultoria.efacturacao.security.SecurityUtils.getCurrentEmpresaId();
        boolean isSuperAdmin = ao.co.hzconsultoria.efacturacao.security.SecurityUtils.isSuperAdmin();
        Estabelecimento est = estabelecimentoRepository.findById(id).orElse(null);
        if (est == null || (!isSuperAdmin && (est.getEmpresa() == null || !est.getEmpresa().getId().equals(currentEmpresaId)))) {
            redirectAttributes.addFlashAttribute("erro", "Estabelecimento não encontrado ou sem permissão.");
            return "redirect:/configuracoes/estabelecimentos";
        }
        carregarModeloEstabelecimentos(model, est, true);
        return "configuracoes/estabelecimentos";
    }

    @PostMapping("/estabelecimentos/salvar")
    public String salvarEstabelecimento(@ModelAttribute Estabelecimento estabelecimento,
            @RequestParam(value = "empresaSelecionadaId", required = false) Long empresaSelecionadaId,
            RedirectAttributes redirectAttributes) {
        Long currentEmpresaId = ao.co.hzconsultoria.efacturacao.security.SecurityUtils.getCurrentEmpresaId();
        boolean isSuperAdmin = ao.co.hzconsultoria.efacturacao.security.SecurityUtils.isSuperAdmin();

        if (estabelecimento.getId() != null) {
            Estabelecimento existente = estabelecimentoRepository.findById(estabelecimento.getId()).orElse(null);
            if (existente != null && (isSuperAdmin || (existente.getEmpresa() != null
                    && existente.getEmpresa().getId().equals(currentEmpresaId)))) {
                estabelecimento.setVisivel(existente.getVisivel());
                if (estabelecimento.getTelefone() == null) {
                    estabelecimento.setTelefone(existente.getTelefone());
                }
            }
        }

        Empresa empresa;
        if (isSuperAdmin && empresaSelecionadaId != null) {
            empresa = empresaRepository.findById(empresaSelecionadaId).orElse(null);
        } else {
            empresa = (currentEmpresaId != null) ? empresaRepository.findById(currentEmpresaId).orElse(null) : null;
        }
        estabelecimento.setEmpresa(empresa);
        estabelecimentoRepository.save(estabelecimento);
        redirectAttributes.addFlashAttribute("mensagem",
                messageSource.getMessage("msg.sucesso.operacao", null, LocaleContextHolder.getLocale()));
        return "redirect:/configuracoes/estabelecimentos";
    }

    @GetMapping("/estabelecimentos/eliminar/{id}")
    public String eliminarEstabelecimento(@PathVariable Long id, RedirectAttributes redirectAttributes) {
        Long currentEmpresaId = ao.co.hzconsultoria.efacturacao.security.SecurityUtils.getCurrentEmpresaId();
        org.springframework.security.core.Authentication auth = org.springframework.security.core.context.SecurityContextHolder
                .getContext().getAuthentication();
        boolean isSuperAdmin = auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_SUPERADMIN"));
        Estabelecimento est = estabelecimentoRepository.findById(id).orElse(null);
        if (est != null
                && (isSuperAdmin || (est.getEmpresa() != null && est.getEmpresa().getId().equals(currentEmpresaId)))) {
            estabelecimentoRepository.deleteById(id);
            redirectAttributes.addFlashAttribute("mensagem",
                    messageSource.getMessage("msg.sucesso.removido", null, LocaleContextHolder.getLocale()));
        }
        return "redirect:/configuracoes/estabelecimentos";
    }

    @GetMapping("/controlo-acesso")
    public String controloAcesso(@RequestParam(value = "usuarioId", required = false) Long usuarioId, Model model) {
        Long empresaId = ao.co.hzconsultoria.efacturacao.security.SecurityUtils.getCurrentEmpresaId();
        org.springframework.security.core.Authentication auth = org.springframework.security.core.context.SecurityContextHolder
                .getContext().getAuthentication();
        boolean isSuperAdmin = auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_SUPERADMIN"));
        List<User> usuarios = isSuperAdmin ? userRepository.findAll() : userRepository.findByEmpresa_Id(empresaId);
        model.addAttribute("usuarios", usuarios);
        List<String> modulos = new java.util.ArrayList<>(
                ao.co.hzconsultoria.efacturacao.config.ModuloItens.ITENS_POR_MODULO.keySet());
        model.addAttribute("modulosList", modulos);
        model.addAttribute("modulosLabels", ao.co.hzconsultoria.efacturacao.config.ModuloItens.MODULO_LABELS);
        if (usuarioId != null) {
            User user = userRepository.findById(usuarioId).orElse(null);
            if (user != null) {
                for (String modulo : modulos) {
                    Optional<PermissaoModulo> opt = permissaoModuloRepository.findByModuloAndUsuario_Id(modulo,
                            usuarioId);
                    boolean isAdmin = "ADMIN".equals(user.getRole());
                    boolean isSuperAdminUser = "SUPERADMIN".equals(user.getRole());
                    boolean deveEstarAtivo = isSuperAdminUser ? true
                            : (isAdmin ? !modulo.equals("PAINEL_GLOBAL")
                                    : ("GESTOR".equals(user.getRole())
                                            ? modulo.matches("DASHBOARD|VENDAS|STOCK|ENTIDADES|FACTURACAO|FINANCEIRO")
                                            : modulo.equals("VENDAS")));
                    if (!opt.isPresent())
                        permissaoModuloRepository.save(new PermissaoModulo(modulo, user, deveEstarAtivo));
                }
                model.addAttribute("usuarioSelecionado", user);
                Map<String, Boolean> permsMap = new HashMap<>();
                permissaoModuloRepository.findByUsuario_Id(usuarioId)
                        .forEach(p -> permsMap.put(p.getModulo(), p.isAtivo()));
                model.addAttribute("permsMap", permsMap);
            }
        }
        return "configuracoes/controlo-acesso";
    }

    @PostMapping("/controlo-acesso/salvar")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> salvarControloAcesso(@RequestBody Map<String, Object> payload) {
        Long usuarioId = Long.valueOf(payload.get("usuarioId").toString());
        List<Map<String, Object>> permissoes = (List<Map<String, Object>>) payload.get("permissoes");
        User user = userRepository.findById(usuarioId).orElse(null);
        if (user != null) {
            for (Map<String, Object> p : permissoes) {
                String modulo = (String) p.get("modulo");
                boolean ativo = (boolean) p.get("ativo");
                permissaoModuloRepository.findByModuloAndUsuario_Id(modulo, usuarioId).ifPresent(perm -> {
                    perm.setAtivo(ativo);
                    permissaoModuloRepository.save(perm);
                });
            }
        }
        Map<String, Object> res = new HashMap<>();
        res.put("sucesso", true);
        return ResponseEntity.ok(res);
    }

    @GetMapping("/empresa/configuracoes")
    public String configuracoeEmpresa(Model model) {
        Long empresaId = ao.co.hzconsultoria.efacturacao.security.SecurityUtils.getCurrentEmpresaId();
        if (empresaId == null)
            return "redirect:/dashboard";
        ConfiguracaoEmpresa config = configuracaoEmpresaService.obterConfiguracao(empresaId);
        model.addAttribute("configuracao", config);
        return "configuracoes/empresa-config";
    }

    @PostMapping("/empresa/salvar-email")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> salvarConfiguracaoEmail(@RequestParam String smtpHost,
            @RequestParam int smtpPorta, @RequestParam String smtpUsername, @RequestParam String smtpPassword,
            @RequestParam String segurancaTipo, @RequestParam String remetente, @RequestParam String nomeRemetente) {
        Long empresaId = ao.co.hzconsultoria.efacturacao.security.SecurityUtils.getCurrentEmpresaId();
        if (empresaId == null || !ao.co.hzconsultoria.efacturacao.security.SecurityUtils.temAcessoEmpresa(empresaId)) {
            Map<String, Object> res = new HashMap<>();
            res.put("sucesso", false);
            res.put("mensagem", "Acesso negado");
            return ResponseEntity.status(403).contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                    .body(res);
        }
        try {
            configuracaoEmpresaService.atualizarConfiguracaoEmail(empresaId, smtpHost, smtpPorta, smtpUsername,
                    smtpPassword, segurancaTipo, remetente, nomeRemetente);
            Map<String, Object> res = new HashMap<>();
            res.put("sucesso", true);
            res.put("mensagem", messageSource.getMessage("msg.sucesso.salvo", null, LocaleContextHolder.getLocale()));
            return ResponseEntity.ok(res);
        } catch (Exception e) {
            Map<String, Object> res = new HashMap<>();
            res.put("sucesso", false);
            res.put("mensagem", "Erro: " + e.getMessage());
            return ResponseEntity.ok(res);
        }
    }

    @PostMapping("/empresa/salvar-storage")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> salvarConfiguracaoStorage(@RequestParam String storageTipo,
            @RequestParam String caminhoBase, @RequestParam int tamanhoMaxFicheiro,
            @RequestParam int tamanhoMaxRequest) {
        Long empresaId = ao.co.hzconsultoria.efacturacao.security.SecurityUtils.getCurrentEmpresaId();
        if (empresaId == null || !ao.co.hzconsultoria.efacturacao.security.SecurityUtils.temAcessoEmpresa(empresaId)) {
            Map<String, Object> res = new HashMap<>();
            res.put("sucesso", false);
            res.put("mensagem", "Acesso negado");
            return ResponseEntity.status(403).contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                    .body(res);
        }
        try {
            configuracaoEmpresaService.atualizarConfiguracaoStorage(empresaId, storageTipo, caminhoBase,
                    tamanhoMaxFicheiro, tamanhoMaxRequest);
            Map<String, Object> res = new HashMap<>();
            res.put("sucesso", true);
            res.put("mensagem", messageSource.getMessage("msg.sucesso.salvo", null, LocaleContextHolder.getLocale()));
            return ResponseEntity.ok(res);
        } catch (Exception e) {
            Map<String, Object> res = new HashMap<>();
            res.put("sucesso", false);
            res.put("mensagem", "Erro: " + e.getMessage());
            return ResponseEntity.ok(res);
        }
    }

    @PostMapping("/empresa/salvar-seguranca")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> salvarPoliticaSeguranca(@RequestParam int tempoExpiracaoSessao,
            @RequestParam(defaultValue = "false") boolean twoFactorAtivo,
            @RequestParam(defaultValue = "true") boolean requireUppercase,
            @RequestParam(defaultValue = "true") boolean requireNumbers,
            @RequestParam(defaultValue = "false") boolean requireSpecialChars,
            @RequestParam int comprimentoMinPassword) {
        Long empresaId = ao.co.hzconsultoria.efacturacao.security.SecurityUtils.getCurrentEmpresaId();
        if (empresaId == null || !ao.co.hzconsultoria.efacturacao.security.SecurityUtils.temAcessoEmpresa(empresaId)) {
            Map<String, Object> res = new HashMap<>();
            res.put("sucesso", false);
            res.put("mensagem", "Acesso negado");
            return ResponseEntity.status(403).contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                    .body(res);
        }
        try {
            configuracaoEmpresaService.atualizarPoliticaSeguranca(empresaId, tempoExpiracaoSessao, twoFactorAtivo,
                    requireUppercase, requireNumbers, requireSpecialChars, comprimentoMinPassword);
            Map<String, Object> res = new HashMap<>();
            res.put("sucesso", true);
            res.put("mensagem", messageSource.getMessage("msg.sucesso.salvo", null, LocaleContextHolder.getLocale()));
            return ResponseEntity.ok(res);
        } catch (Exception e) {
            Map<String, Object> res = new HashMap<>();
            res.put("sucesso", false);
            res.put("mensagem", "Erro: " + e.getMessage());
            return ResponseEntity.ok(res);
        }
    }

    @PostMapping("/empresa/salvar-agt")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> salvarConfiguracaoAGT(
            @RequestParam(defaultValue = "false") boolean habilitada, @RequestParam String urlServico,
            @RequestParam String usuario, @RequestParam String senha,
            @RequestParam(required = false) String certificado) {
        Long empresaId = ao.co.hzconsultoria.efacturacao.security.SecurityUtils.getCurrentEmpresaId();
        if (empresaId == null || !ao.co.hzconsultoria.efacturacao.security.SecurityUtils.temAcessoEmpresa(empresaId)) {
            Map<String, Object> res = new HashMap<>();
            res.put("sucesso", false);
            res.put("mensagem", "Acesso negado");
            return ResponseEntity.status(403).contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                    .body(res);
        }
        try {
            configuracaoEmpresaService.atualizarConfiguracaoAGT(empresaId, habilitada, urlServico, usuario, senha,
                    certificado != null ? certificado : "");
            Map<String, Object> res = new HashMap<>();
            res.put("sucesso", true);
            res.put("mensagem", messageSource.getMessage("msg.sucesso.salvo", null, LocaleContextHolder.getLocale()));
            return ResponseEntity.ok(res);
        } catch (Exception e) {
            Map<String, Object> res = new HashMap<>();
            res.put("sucesso", false);
            res.put("mensagem", "Erro: " + e.getMessage());
            return ResponseEntity.ok(res);
        }
    }
}
