package org.drools.model.codegen.execmodel.smap.verification;

/**
 * Domain object for SMAP verification test
 */
public class Customer {
    private String name;
    private int age;
    private String status;
    private double discount;

    public Customer(String name, int age) {
        this.name = name;
        this.age = age;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public int getAge() {
        return age;
    }

    public void setAge(int age) {
        this.age = age;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public double getDiscount() {
        return discount;
    }

    public void setDiscount(double discount) {
        this.discount = discount;
    }

    @Override
    public String toString() {
        return "Customer{name='" + name + "', age=" + age +
               ", status='" + status + "', discount=" + discount + "}";
    }
}
