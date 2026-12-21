package ao.co.hzconsultoria.efacturacao.component;

import ao.co.hzconsultoria.efacturacao.model.*;
import ao.co.hzconsultoria.efacturacao.repository.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Component
public class DataMigrationComponent implements CommandLineRunner {

    @Autowired
    private EmpresaRepository empresaRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ProdutoRepository produtoRepository;

    @Autowired
    private ClienteRepository clienteRepository;

    @Autowired
    private FaturaRepository faturaRepository;

    @Autowired
    private CompraRepository compraRepository;

    @Autowired
    private CategoriaRepository categoriaRepository;

    @Autowired
    private SerieRepository serieRepository;

    @Autowired
    private DespesaRepository despesaRepository;

    @Autowired
    private EstabelecimentoRepository estabelecimentoRepository;
    
    @Autowired
    private PermissaoModuloRepository permissaoRepo;

    @Autowired
    private RegimeFiscalRepository regimeFiscalRepository;

    @Autowired
    private org.springframework.security.crypto.password.PasswordEncoder passwordEncoder;

    @Override
    @Transactional
    public void run(String... args) throws Exception {
        System.out.println(">>> Iniciando Migração e Seed de Dados Multi-Empresa...");

        // 1a. Garantir Regimes Fiscais Padrão
        if (regimeFiscalRepository.count() == 0) {
            regimeFiscalRepository.save(new RegimeFiscal("Regime Geral", "GERAL",
                    "Para empresas com faturação superior a 350 Milhões de Kwanzas.", "fas fa-balance-scale"));
            regimeFiscalRepository.save(new RegimeFiscal("Regime Simplificado", "SIMPLIFICADO",
                    "Para PMEs com faturação entre 10 e 350 milhões de Kwanzas", "fas fa-shield-alt"));
            regimeFiscalRepository.save(new RegimeFiscal("Regime de Exclusão", "EXCLUSAO",
                    "Para negócios menores, com faturação inferior a 10 milhões de Kwanzas", "fas fa-ban"));
            System.out.println(">>> Regimes Fiscais Padrão inicializados.");
        }

        // 1b. Garantir apenas que o superadmin existe e não tem empresa associada
        if (!userRepository.findByLogin("superadmin").isPresent()) {
            User superAdmin = new User();
            superAdmin.setLogin("superadmin");
            superAdmin.setNome("Super Administrador");
            superAdmin.setSenha(passwordEncoder.encode("superadmin@2026"));
            superAdmin.setRole("ROLE_SUPERADMIN");
            superAdmin.setEmpresa(null); // SuperAdmin nunca tem empresa associada
            userRepository.save(superAdmin);
            System.out.println(">>> Utilizador 'superadmin' criado com sucesso.");
        } else {
            // Garantir que o SuperAdmin existente não tem empresa associada
            userRepository.findByLogin("superadmin").ifPresent(sa -> {
                if (sa.getEmpresa() != null) {
                    sa.setEmpresa(null);
                    userRepository.save(sa);
                    System.out.println(">>> SuperAdmin desassociado da empresa (correcção automática).");
                }
            });
        }

        // 2. Garantir Permissões de Módulos Padrão para utilizadores existentes
        inicializarPermissoesModulos();

        System.out.println(">>> Migração e Seed concluídos com sucesso.");
    }

    private void inicializarPermissoesModulos() {
        String[] modulos = {"DASHBOARD", "VENDAS", "STOCK", "ENTIDADES", "FACTURACAO", "FINANCEIRO", "ADMINISTRACAO"};
        List<User> usuarios = userRepository.findAll();
        
        for (User user : usuarios) {
            String role = user.getRole() != null ? user.getRole().trim().toUpperCase() : "";
            if ("ROLE_SUPERADMIN".equals(role) || "SUPERADMIN".equals(role)) continue; // SuperAdmin não precisa de registos de permissão

            boolean isAdmin = "ROLE_ADMIN".equals(role) || "ADMIN".equals(role);
            
            for (String modulo : modulos) {
                Optional<PermissaoModulo> existingOpt = permissaoRepo.findByModuloAndUsuario_Id(modulo, user.getId());
                if (!existingOpt.isPresent()) {
                    // ADMIN tem acesso a tudo. Outros apenas a VENDAS por padrão.
                    boolean ativo = isAdmin || ("VENDAS".equals(modulo));
                    permissaoRepo.save(new PermissaoModulo(modulo, user, ativo));
                }
            }

            // Correcção automática para utilizadores ADMIN afectados pelo bug anterior ("ADMIN" sem prefixo "ROLE_")
            if (isAdmin) {
                List<PermissaoModulo> permsAdmin = permissaoRepo.findByUsuario_Id(user.getId());
                boolean todosNaoVendasInativos = permsAdmin.stream()
                        .filter(p -> !"VENDAS".equals(p.getModulo()))
                        .allMatch(p -> !p.isAtivo());
                if (todosNaoVendasInativos && !permsAdmin.isEmpty()) {
                    for (PermissaoModulo p : permsAdmin) {
                        if (!p.isAtivo()) {
                            p.setAtivo(true);
                            permissaoRepo.save(p);
                        }
                    }
                    System.out.println(">>> Permissões de ADMIN restauradas automaticamente para: " + user.getLogin());
                }
            }
        }
        System.out.println(">>> Permissões de módulos inicializadas por utilizador.");
    }
}
